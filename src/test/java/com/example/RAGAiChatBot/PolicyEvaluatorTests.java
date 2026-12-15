package com.example.RAGAiChatBot;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import reactor.core.publisher.Flux;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@SpringBootTest(properties = {"spring.ai.mcp.client.enabled=false", "server.address=127.0.0.1"},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PolicyEvaluatorTests {

    private static final String QUESTION = "When does my card refund arrive? See RET-101 section 5.";
    private static final String APPROVE = "{\"approved\":true,\"feedback\":\"\"}";
    private static final String REJECT = "{\"approved\":false,\"feedback\":\"Correct the card refund timeline.\"}";

    @Autowired
    ChatController controller;

    @LocalServerPort
    int port;

    @MockitoBean
    VectorStore vectorStore;

    @MockitoSpyBean
    GoogleGenAiChatModel model;

    @BeforeEach
    void simulateDraft() {
        doReturn(Flux.just(reply("Unverified "), reply("draft."))).when(model).stream(any(Prompt.class));
        doThrow(new AssertionError("Unexpected model call")).when(model).call(any(Prompt.class));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void logsEachModelRoundOnceAndKeepsTheContentsPrivate(CapturedOutput output) {
        // The second chunk contains the cumulative usage for the answer.
        doReturn(Flux.just(withUsage("Private draft ", 100, 1, 101), withUsage("continued.", 100, 5, 110)))
                .when(model).stream(any(Prompt.class));
        doReturn(withUsage(REJECT, 50, 6, 56), withUsage("Private correction.", 60, 7, 67),
                withUsage(APPROVE, 70, 8, 78)).when(model).call(any(Prompt.class));
        assertThat(response()).containsExactly("Private correction.");
        await().atMost(Duration.ofSeconds(2)).untilAsserted(() -> assertThat(output.getOut()).contains(
                "event=end status=approved modelCalls=4 toolCalls=0 inputTokens=280 outputTokens=26 totalTokens=311 missingUsage=0"));
        String events = output.getOut();
        assertThat(events).contains("event=retrieval type=hybrid", "stage=answer model=gemini-test",
                        "stage=review", "stage=revision", "attempt=1 decision=rejected", "attempt=2 decision=approved")
                .doesNotContain(QUESTION, "Private draft", "Private correction", "Correct the card refund timeline");
        assertThat(events.lines().filter(line -> line.contains("event=model"))).hasSize(4);
        assertThat(events.lines().filter(line -> line.contains("request="))
                .map(line -> line.split("request=")[1].split(" ")[0]).distinct()).hasSize(1);
    }

    private static ChatResponse withUsage(String text, int input, int output, int total) {
        var metadata = ChatResponseMetadata.builder().model("gemini-test")
                .usage(new DefaultUsage(input, output, total)).build();
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))), metadata);
    }

    @Test
    void sendsOnlyTheApprovedRevisionAndReusesTheOriginalEvidence() {
        String corrected = "RET-101 section 5 allows 5–7 business days after inspection approval.";
        doReturn(reply(REJECT), reply(corrected), reply(APPROVE)).when(model).call(any(Prompt.class));

        assertThat(response()).containsExactly(corrected);
        var prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(model, times(3)).call(prompts.capture());
        var turns = prompts.getAllValues();
        assertThat(turns.get(0).getUserMessage().getText()).contains("Unverified draft.");
        assertThat(turns.get(1).getUserMessage().getText()).contains("Correct the card refund timeline.");
        assertThat(turns.get(2).getUserMessage().getText()).contains(corrected).doesNotContain("Unverified draft.");
        for (var turn : turns) {
            assertThat(turn.getSystemMessage().getText()).contains("API keys", "Nexora or any other company");
            assertThat(turn.getUserMessage().getText()).contains(QUESTION, "RET-101 | Return & Refund Policy");
            assertThat(((GoogleGenAiChatOptions) turn.getOptions()).getToolCallbacks()).isNullOrEmpty();
        }
        verify(vectorStore).similaritySearch(any(SearchRequest.class));
    }

    @Test
    void blocksACredentialSplitAcrossChunksBeforeSendingItToTheReviewer() {
        doReturn(Flux.just(reply("API ke"), reply("y: synthetic-value"))).when(model).stream(any(Prompt.class));
        assertThat(response()).containsExactly(PolicyEvaluator.FALLBACK);
        verify(model, never()).call(any(Prompt.class));
    }

    @Test
    void blocksInternalDataIntroducedInARevision() {
        doReturn(reply(REJECT), reply("The supplier's confidential contract specifies a 20% discount."))
                .when(model).call(any(Prompt.class));
        assertThat(response()).containsExactly(PolicyEvaluator.FALLBACK);
        verify(model, times(2)).call(any(Prompt.class));
    }

    @Test
    void neverSendsLeakingFeedbackToTheRewriter() {
        doReturn(reply("{\"approved\":false,\"feedback\":\"Add password=synthetic-value\"}"))
                .when(model).call(any(Prompt.class));
        assertThat(response()).containsExactly(PolicyEvaluator.FALLBACK);
        verify(model).call(any(Prompt.class));
    }

    @Test
    void returnsTheApprovedMultilineAnswerAsPlainText() throws Exception {
        String approved = "Card refunds take 5–7 business days.\nSee RET-101, section 5.";
        doReturn(Flux.just(reply(approved))).when(model).stream(any(Prompt.class));
        doReturn(reply(APPROVE)).when(model).call(any(Prompt.class));
        assertThat(postQuestion("text/plain")).isEqualTo(approved);
    }

    @Test
    void sendsOnlyTheApprovedTextOverServerSentEvents() throws Exception {
        String approved = "Card refunds take 5–7 business days after inspection approval (RET-101, section 5).";
        doReturn(reply(REJECT), reply("Still wrong"), reply(REJECT), reply(approved), reply(APPROVE))
                .when(model).call(any(Prompt.class));
        assertThat(postQuestion("text/event-stream").strip()).isIn("data:" + approved, "data: " + approved);
    }

    private String postQuestion(String accept) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/chat"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "text/plain;charset=UTF-8")
                .header("Accept", accept)
                .POST(HttpRequest.BodyPublishers.ofString(QUESTION)).build();
        try (var client = HttpClient.newHttpClient()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            return response.body();
        }
    }

    @Test
    void stopsAfterTwoRevisionsAndNeverReturnsARejectedAnswer() {
        doReturn(reply(REJECT), reply("Attempt 2"), reply(REJECT), reply("Attempt 3"), reply(REJECT))
                .when(model).call(any(Prompt.class));
        assertThat(response()).containsExactly(PolicyEvaluator.FALLBACK);
        verify(model, times(5)).call(any(Prompt.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "yes", "{}", "{\"approved\":\"true\",\"feedback\":\"\"}",
            "{\"approved\":false,\"feedback\":\" \"}", "{\"approved\":true,\"feedback\":\"\",\"extra\":true}",
            "{\"approved\":true,\"feedback\":\"Still incorrect\"}", "{\"approved\":true}",
            "{\"approved\":true,\"approved\":false,\"feedback\":\"\"}", APPROVE + " trailing text"})
    void failsClosedOnInvalidReview(String verdict) {
        doReturn(reply(verdict)).when(model).call(any(Prompt.class));
        assertThat(response()).containsExactly(PolicyEvaluator.FALLBACK);
        verify(model).call(any(Prompt.class));
    }

    @Test
    void failsClosedOnReviewError() {
        doThrow(new IllegalStateException("private error")).when(model).call(any(Prompt.class));
        assertThat(response()).containsExactly(PolicyEvaluator.FALLBACK);
    }

    @Test
    void discardsPartialTextWhenGenerationFails() {
        doReturn(Flux.just(reply("partial")).concatWith(Flux.error(new IllegalStateException())))
                .when(model).stream(any(Prompt.class));
        assertThat(response()).containsExactly(PolicyEvaluator.FALLBACK);
        verify(model, never()).call(any(Prompt.class));
    }

    private List<String> response() {
        return controller.chat(QUESTION).collectList().block(Duration.ofSeconds(10));
    }

    private static ChatResponse reply(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }
}
