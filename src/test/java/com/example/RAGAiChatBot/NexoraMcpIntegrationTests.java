package com.example.RAGAiChatBot;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import reactor.core.publisher.Flux;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
@EnabledIfSystemProperty(named = "nexora.integration", matches = "true")
class NexoraMcpIntegrationTests {

    @Autowired
    ChatController controller;

    @MockitoBean
    VectorStore vectorStore;

    @MockitoSpyBean
    GoogleGenAiChatModel model;

    @ParameterizedTest
    @ExtendWith(OutputCaptureExtension.class)
    @CsvSource(delimiter = '|', textBlock = """
            List all policies         | list_policies   | {}                            | shipping_delivery.pdf
            How long do refunds take? | search_policies | {"query":"refund processing"} | 5–7 business days
            Read RET-101              | read_policy     | {"policyId":"RET-101"}        | 6. Exceptions and escalation
            """)
    void streamsAnAnswerUsingVectorContextAndTheLivePolicyServer(
            String question, String toolName, String arguments, String expectedText, CapturedOutput output) {
        when(vectorStore.similaritySearch(any(SearchRequest.class)))
                .thenReturn(List.of(new Document(PolicyChunker.SCHEMA + ":RET-101:5", "Semantic result", Map.of())));
        doAnswer(invocation -> {
            Prompt review = invocation.getArgument(0);
            var options = (GoogleGenAiChatOptions) review.getOptions();
            assertThat(options.getToolCallbacks()).isNullOrEmpty();
            assertThat(options.getResponseMimeType()).isEqualTo("application/json");
            assertThat(review.getUserMessage().getText()).contains(question,
                    "RET-101 | Return & Refund Policy", "See RET-101 section 5.", toolName, expectedText,
                    "\"calls\":[{", "\"results\":[{");
            return new ChatResponse(List.of(new Generation(new AssistantMessage(
                    "{\"approved\":true,\"feedback\":\"\"}"))));
        }).when(model).call(any(Prompt.class));
        doAnswer(invocation -> {
            Prompt prompt = invocation.getArgument(0);
            assertThat(prompt.getUserMessage().getText()).contains("RET-101 | Return & Refund Policy", "5. Refund processing");
            var options = (GoogleGenAiChatOptions) prompt.getOptions();
            if (prompt.getInstructions().getLast() instanceof ToolResponseMessage tools) {
                assertThat(options.getToolCallbacks()).isNullOrEmpty();
                assertThat(options.getToolChoice()).isNull();
                var result = tools.getResponses().getFirst();
                assertThat(result.name()).isEqualTo(toolName);
                assertThat(result.responseData()).contains("RET-101", expectedText);
                return reply(new AssistantMessage("See RET-101 section 5."));
            }

            assertThat(options.getToolCallbacks()).extracting(tool -> tool.getToolDefinition().name())
                    .containsExactly(toolName);
            assertThat(options.getToolChoice().mode()).isEqualTo(GoogleGenAiChatOptions.ToolChoice.Mode.ANY);
            assertThat(options.getToolChoice().allowedFunctionNames()).containsExactly(toolName);
            var call = new AssistantMessage.ToolCall("call-1", "function", toolName, arguments);
            return reply(AssistantMessage.builder().toolCalls(List.of(call)).build());
        }).when(model).stream(any(Prompt.class));

        String answer = controller.chat(question).single().block(Duration.ofSeconds(30));
        assertThat(answer).isEqualTo("See RET-101 section 5.");
        verify(vectorStore).similaritySearch(any(SearchRequest.class));
        verify(model).call(any(Prompt.class));
        await().atMost(Duration.ofSeconds(2)).untilAsserted(() -> assertThat(output.getOut()).contains(
                "event=end status=approved modelCalls=3 toolCalls=1 inputTokens=20 outputTokens=10 totalTokens=30 missingUsage=1"));
        assertThat(output.getOut()).contains("event=route tool=" + toolName,
                        "event=retrieval type=hybrid semanticHits=1 keywordHits=", "usage=unavailable",
                        "event=tool tool=" + toolName + " status=success durationMs=", "stage=tool_request")
                .doesNotContain(question, expectedText, "See RET-101 section 5.");
    }

    private Flux<ChatResponse> reply(AssistantMessage message) {
        // Both generator rounds report usage. The reviewer above deliberately omits it.
        var metadata = ChatResponseMetadata.builder().usage(new DefaultUsage(10, 5)).build();
        return Flux.just(new ChatResponse(List.of(new Generation(message)), metadata));
    }
}
