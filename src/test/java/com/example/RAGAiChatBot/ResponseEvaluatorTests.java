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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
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

@SpringBootTest(properties = "server.address=127.0.0.1",
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ResponseEvaluatorTests {

    private static final String QUESTION = "Explain the water cycle in one sentence.";
    private static final String APPROVE = "{\"approved\":true,\"feedback\":\"\"}";
    private static final String REJECT = "{\"approved\":false,\"feedback\":\"Include evaporation.\"}";

    @Autowired
    ChatService service;

    @LocalServerPort
    int port;

    @MockitoSpyBean
    GoogleGenAiChatModel model;

    @BeforeEach
    void simulateDraft() {
        doReturn(Flux.just(reply("Unverified "), reply("draft."))).when(model).stream(any(Prompt.class));
        doThrow(new AssertionError("Unexpected model call")).when(model).call(any(Prompt.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Write a short story about a kite.", "Explain {x} in plain English.",
            "Translate this into French: Nice to meet you.", "सूरज क्यों चमकता है?"})
    void sendsTheLiteralPromptWithNoExtraContextOrTools(String input) {
        doReturn(reply(APPROVE)).when(model).call(any(Prompt.class));
        assertThat(service.ask(input, "test", null).block(Duration.ofSeconds(10)).text()).isEqualTo("Unverified draft.");

        var prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(model).stream(prompt.capture());
        var request = prompt.getValue();
        assertThat(request.getInstructions()).hasSize(2);
        assertThat(request.getUserMessage().getText()).isEqualTo(input);
        assertThat(request.getSystemMessage().getText()).contains("API keys", "Generate text only");
        var options = (GoogleGenAiChatOptions) request.getOptions();
        assertThat(options.getToolCallbacks()).isNullOrEmpty();
        assertThat(options.getToolChoice()).isNull();
        assertThat(options.getGoogleSearchRetrieval()).isFalse();
        verify(model).call(any(Prompt.class));
    }

    @Test
    void rejectsUnexpectedToolRequestsEvenWhenAccompaniedByText() {
        var tool = new AssistantMessage.ToolCall("1", "function", "unexpected", "{}");
        var message = AssistantMessage.builder().content("Unverified text").toolCalls(List.of(tool)).build();
        doReturn(Flux.just(new ChatResponse(List.of(new Generation(message))))).when(model).stream(any(Prompt.class));

        assertThat(response()).containsExactly(ResponseEvaluator.FALLBACK);
        verify(model, never()).call(any(Prompt.class));
    }

    @Test
    void failsClosedOnAnEmptyModelStream() {
        doReturn(Flux.empty()).when(model).stream(any(Prompt.class));
        assertThat(response()).containsExactly(ResponseEvaluator.FALLBACK);
        verify(model, never()).call(any(Prompt.class));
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
                "event=end status=approved modelCalls=4 inputTokens=280 outputTokens=26 totalTokens=311 missingUsage=0"));
        String events = output.getOut();
        assertThat(events).contains("stage=answer model=gemini-test",
                        "stage=review", "stage=revision", "attempt=1 decision=rejected", "attempt=2 decision=approved")
                .doesNotContain(QUESTION, "Private draft", "Private correction", "Include evaporation");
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
    void reviewsEachRevisionAgainstTheOriginalPrompt() {
        String corrected = "Water moves through evaporation, condensation and precipitation.";
        doReturn(reply(REJECT), reply(corrected), reply(APPROVE)).when(model).call(any(Prompt.class));

        assertThat(response()).containsExactly(corrected);
        var prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(model, times(3)).call(prompts.capture());
        var turns = prompts.getAllValues();
        assertThat(turns.get(0).getUserMessage().getText()).contains("Unverified draft.");
        assertThat(turns.get(1).getUserMessage().getText()).contains("Include evaporation.");
        assertThat(turns.get(2).getUserMessage().getText()).contains(corrected).doesNotContain("Unverified draft.");
        for (var turn : turns) {
            assertThat(turn.getSystemMessage().getText()).contains("API keys", "Nexora or any other company");
            assertThat(turn.getUserMessage().getText()).contains(QUESTION).doesNotContain("\"evidence\"");
            assertThat(((GoogleGenAiChatOptions) turn.getOptions()).getToolCallbacks()).isNullOrEmpty();
        }
    }

    @Test
    void blocksACredentialSplitAcrossChunksBeforeSendingItToTheReviewer() {
        doReturn(Flux.just(reply("API ke"), reply("y: synthetic-value"))).when(model).stream(any(Prompt.class));
        assertThat(response()).containsExactly(ResponseEvaluator.FALLBACK);
        verify(model, never()).call(any(Prompt.class));
    }

    @Test
    void blocksInternalDataIntroducedInARevision() {
        doReturn(reply(REJECT), reply("The supplier's confidential contract specifies a 20% discount."))
                .when(model).call(any(Prompt.class));
        assertThat(response()).containsExactly(ResponseEvaluator.FALLBACK);
        verify(model, times(2)).call(any(Prompt.class));
    }

    @Test
    void neverSendsLeakingFeedbackToTheRewriter() {
        doReturn(reply("{\"approved\":false,\"feedback\":\"Add password=synthetic-value\"}"))
                .when(model).call(any(Prompt.class));
        assertThat(response()).containsExactly(ResponseEvaluator.FALLBACK);
        verify(model).call(any(Prompt.class));
    }

    @Test
    void rejectsFileUploadsBeforeCallingTheModel() throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/chat"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/pdf")
                .POST(HttpRequest.BodyPublishers.ofString("Not a text prompt")).build();
        try (var client = HttpClient.newHttpClient()) {
            assertThat(client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(415);
        }
        verify(model, never()).stream(any(Prompt.class));
        verify(model, never()).call(any(Prompt.class));
    }

    @Test
    void returnsTheApprovedMultilineAnswerAsPlainText() throws Exception {
        String approved = "Water evaporates.\nClouds form — then it rains.";
        doReturn(Flux.just(reply(approved))).when(model).stream(any(Prompt.class));
        doReturn(reply(APPROVE)).when(model).call(any(Prompt.class));
        assertThat(postQuestion("text/plain")).isEqualTo(approved);
    }

    @Test
    void sendsOnlyTheApprovedTextOverServerSentEvents() throws Exception {
        String approved = "Water evaporates, condenses and falls as rain.";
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
        assertThat(response()).containsExactly(ResponseEvaluator.FALLBACK);
        verify(model, times(5)).call(any(Prompt.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "yes", "{}", "{\"approved\":\"true\",\"feedback\":\"\"}",
            "{\"approved\":false,\"feedback\":\" \"}", "{\"approved\":true,\"feedback\":\"\",\"extra\":true}",
            "{\"approved\":true,\"feedback\":\"Still incorrect\"}", "{\"approved\":true}",
            "{\"approved\":true,\"approved\":false,\"feedback\":\"\"}", APPROVE + " trailing text"})
    void failsClosedOnInvalidReview(String verdict) {
        doReturn(reply(verdict)).when(model).call(any(Prompt.class));
        assertThat(response()).containsExactly(ResponseEvaluator.FALLBACK);
        verify(model).call(any(Prompt.class));
    }

    @Test
    void failsClosedOnReviewError() {
        doThrow(new IllegalStateException("private error")).when(model).call(any(Prompt.class));
        assertThat(response()).containsExactly(ResponseEvaluator.FALLBACK);
    }

    @Test
    void discardsPartialTextWhenGenerationFails() {
        doReturn(Flux.just(reply("partial")).concatWith(Flux.error(new IllegalStateException())))
                .when(model).stream(any(Prompt.class));
        assertThat(response()).containsExactly(ResponseEvaluator.FALLBACK);
        verify(model, never()).call(any(Prompt.class));
    }

    private List<String> response() {
        return service.ask(QUESTION, "test", null).map(ChatService.Reply::text).flux().collectList().block(Duration.ofSeconds(10));
    }

    private static ChatResponse reply(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }
}
