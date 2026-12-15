package com.example.RAGAiChatBot;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HybridPolicyRetrieverTests {

    private final VectorStore store = mock(VectorStore.class);
    private HybridPolicyRetriever retriever;
    private List<Document> sections;

    @BeforeAll
    void indexPdfs() throws IOException {
        var pdfs = new PathMatchingResourcePatternResolver().getResources("classpath*:/nexora_rag_policies/*.pdf");
        retriever = new HybridPolicyRetriever(store, pdfs);
        ArgumentCaptor<List<Document>> documents = ArgumentCaptor.captor();
        verify(store).add(documents.capture());
        sections = documents.getValue();
    }

    @BeforeEach
    void clearSemanticResults() {
        reset(store);
    }

    @AfterAll
    void close() throws IOException {
        retriever.close();
    }

    @Test
    void indexesCompleteNumberedSectionsWithStableIdentities() {
        assertThat(sections).hasSize(24).extracting(Document::getId).doesNotHaveDuplicates();
        for (String policy : List.of("CAN-103", "RET-101", "SHP-102", "WAR-104")) {
            for (int i = 1; i <= 6; i++) {
                Document section = section(policy + ":" + i);
                assertThat(section.getMetadata()).containsEntry("policy_id", policy)
                        .containsEntry("chunk_schema", PolicyChunker.SCHEMA)
                        .containsKeys("source", "heading", "title", "section_number");
            }
        }
        assertThat(section("RET-101:5").getText())
                .contains("5. Refund processing", "5–7 business days", "undelivered orders.")
                .doesNotContain("6. Exceptions", "FICTIONAL RAG TEST DATA");
    }

    @Test
    void rejectsMissingOrDuplicatePolicies() {
        var pdf = new ClassPathResource("nexora_rag_policies/return_refund.pdf");
        assertThatThrownBy(PolicyChunker::readAll).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> PolicyChunker.readAll(pdf, pdf))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Duplicate policy section");
    }

    @Test
    void rejectsUnstructuredDocumentsInsteadOfSilentlyOmittingThem() {
        assertThatThrownBy(() -> PolicyChunker.split("bad.pdf", "Unreadable")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PolicyChunker.split("empty.pdf", "Returns\nPolicy ID: RET-101\nNo sections"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            refund processing                  | RET-101:5
            non-returnable products            | RET-101:2
            liquid damage                      | WAR-104:2
            Warranty duration                  | WAR-104:1
            express delivery costs             | SHP-102:1
            How many delivery attempts?        | SHP-102:4
            address modifications              | CAN-103:3
            cancellation refunds               | CAN-103:5
            What is the COD handling fee?       | SHP-102:3
            """)
    void ranksKeywordMatchesWithoutSemanticHits(String query, String expected) {
        assertThat(retriever.retrieve(query).sections()).startsWith(section(expected));
    }

    @Test
    void acceptsSemanticOnlyMatchesAndExcludesUnknownOrDuplicateIds() {
        var semantic = section("SHP-102:5");
        when(store.similaritySearch(any(SearchRequest.class)))
                .thenReturn(List.of(new Document("obsolete chunk"), semantic, semantic));
        assertThat(retriever.retrieve("parcelgone").sections()).containsExactly(semantic);
        var request = ArgumentCaptor.forClass(SearchRequest.class);
        verify(store).similaritySearch(request.capture());
        assertThat(request.getValue().getFilterExpression().toString()).contains("chunk_schema", PolicyChunker.SCHEMA);
    }

    @Test
    void combinesBothSourcesAndDeduplicatesBySectionId() {
        var semantic = section("SHP-102:5");
        var keyword = section("RET-101:5");
        when(store.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(semantic, keyword));
        var results = retriever.retrieve("refund").sections();
        assertThat(results).contains(semantic, keyword).doesNotHaveDuplicates().hasSizeLessThanOrEqualTo(5);
    }

    @Test
    void reranksAnExactHeadingAheadOfACompetingSemanticHit() {
        when(store.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(section("CAN-103:5")));
        assertThat(retriever.retrieve("refund processing").sections()).startsWith(section("RET-101:5"));
    }

    @Test
    void honorsAnExplicitCitationEvenWhenTheSemanticHitIsWrong() {
        when(store.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(section("CAN-103:5")));
        assertThat(retriever.retrieve("What does ret-101 section 6 say?").sections()).startsWith(section("RET-101:6"));
    }

    @Test
    void keepsBothCitationsForAComparison() {
        var results = retriever.retrieve("Compare RET-101 section 5 with CAN-103 section 5").sections();
        assertThat(results.subList(0, 2)).containsExactlyInAnyOrder(section("RET-101:5"), section("CAN-103:5"));
    }

    @Test
    void returnsNoContextWhenNeitherSourceMatches() {
        assertThat(retriever.retrieve("unicorn").sections()).isEmpty();
    }

    private Document section(String key) {
        return sections.stream().filter(doc -> doc.getId().equals(PolicyChunker.SCHEMA + ":" + key))
                .findFirst().orElseThrow();
    }
}
