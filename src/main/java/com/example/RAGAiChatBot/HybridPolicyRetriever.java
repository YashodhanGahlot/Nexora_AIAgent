package com.example.RAGAiChatBot;

import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
final class HybridPolicyRetriever implements AutoCloseable {

    private static final int CANDIDATES_PER_SOURCE = 12;
    private static final double RANK_OFFSET = 8;

    private final VectorStore vectorStore;
    private final PolicyKeywordIndex keywords;
    private final PolicyReranker reranker;

    HybridPolicyRetriever(VectorStore vectorStore,
                          @Value("classpath*:/nexora_rag_policies/*.pdf") Resource[] pdfs) throws IOException {
        this.vectorStore = vectorStore;
        var documents = PolicyChunker.readAll(pdfs);
        vectorStore.add(documents);
        keywords = new PolicyKeywordIndex(documents);
        reranker = new PolicyReranker(documents, keywords);
    }

    record Retrieval(List<Document> sections, int semanticHits, int keywordHits, int uniqueHits) {}

    Retrieval retrieve(String query) {
        var request = SearchRequest.builder().query(query)
                .filterExpression(new FilterExpressionBuilder().eq("chunk_schema", PolicyChunker.SCHEMA).build())
                .topK(CANDIDATES_PER_SOURCE).build();
        var semanticIds = vectorStore.similaritySearch(request).stream()
                .map(Document::getId).filter(reranker::contains).distinct().toList();

        try {
            var terms = keywords.terms(query);
            var keywordIds = keywords.search(terms, CANDIDATES_PER_SOURCE);
            var scores = new HashMap<String, Double>();
            addRanks(scores, semanticIds);
            addRanks(scores, keywordIds);
            return new Retrieval(reranker.rank(query, terms, scores),
                    semanticIds.size(), keywordIds.size(), scores.size());
        } catch (IOException e) {
            throw new UncheckedIOException("Unable to search the in-memory policy index", e);
        }
    }

    // Reciprocal rank fusion keeps BM25 and vector similarity on comparable scales.
    private static void addRanks(Map<String, Double> scores, List<String> ids) {
        for (int i = 0; i < ids.size(); i++) {
            scores.merge(ids.get(i), (RANK_OFFSET + 1) / (RANK_OFFSET + i + 1), Double::sum);
        }
    }

    @Override
    public void close() throws IOException {
        keywords.close();
    }
}
