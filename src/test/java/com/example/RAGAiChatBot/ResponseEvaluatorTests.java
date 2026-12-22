package com.example.RAGAiChatBot;

import com.google.genai.errors.ClientException;
import io.modelcontextprotocol.client.McpSyncClient;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import static com.example.RAGAiChatBot.support.ModelResponses.APPROVE;
import static com.example.RAGAiChatBot.support.ModelResponses.reply;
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
@MockitoBean(types = McpSyncClient.class)
class ResponseEvaluatorTests {

    private static final String QUESTION = "Explain the water cycle in one sentence.";
    private static final String REJECT = "{\"approved\":false,\"feedback\":\"Include evaporation.\"}";

    @Autowired
    ChatService service;

    @LocalServerPort
    int port;

    @MockitoBean LookupPlanner planner;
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
        assertThat(options.getModel()).isEqualTo("gemini-3.5-flash-lite");
        var review = ArgumentCaptor.forClass(Prompt.class);
        verify(model).call(review.capture());
        var reviewOptions = (GoogleGenAiChatOptions) review.getValue().getOptions();
        assertThat(reviewOptions.getModel()).isEqualTo(options.getModel());
        assertThat(reviewOptions.getToolCallbacks()).isNullOrEmpty();
        assertThat(reviewOptions.getOutputSchema()).isNotNull();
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
        doReturn(Flux.just(withUsage("Private draft ", 100, 1, 101), withUsage("continued.", 100, 5, 110)),
                Flux.just(withUsage("Private correction.", 60, 7, 67)))
                .when(model).stream(any(Prompt.class));
        doReturn(withUsage(REJECT, 50, 6, 56), withUsage(APPROVE, 70, 8, 78)).when(model).call(any(Prompt.class));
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
        doReturn(Flux.just(reply("Unverified draft.")), Flux.just(reply(corrected))).when(model).stream(any(Prompt.class));
        doReturn(reply(REJECT), reply(APPROVE)).when(model).call(any(Prompt.class));

        assertThat(response()).containsExactly(corrected);
        var prompts = ArgumentCaptor.forClass(Prompt.class);
        var drafts = ArgumentCaptor.forClass(Prompt.class);
        verify(model, times(2)).stream(drafts.capture());
        verify(model, times(2)).call(prompts.capture());
        var turns = List.of(prompts.getAllValues().getFirst(), drafts.getValue(), prompts.getValue());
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
        doReturn(Flux.just(reply("First draft.")), Flux.just(reply("The supplier's confidential "),
                reply("contract specifies a 20% discount."))).when(model).stream(any(Prompt.class));
        doReturn(reply(REJECT)).when(model).call(any(Prompt.class));
        assertThat(response()).containsExactly(ResponseEvaluator.FALLBACK);
        verify(model, times(2)).stream(any(Prompt.class));
        verify(model).call(any(Prompt.class));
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
        assertThat(postQuestion("*/*")).isEqualTo(approved);
    }

    @Test
    void sendsOnlyTheApprovedTextOverServerSentEvents() throws Exception {
        String approved = "Water cycle🌧️\n\n  Clouds form.\r\ndata: rain — बारिश";
        doReturn(Flux.just(reply("Unverified draft.")), Flux.just(reply("Still wrong")),
                Flux.just(reply(approved))).when(model).stream(any(Prompt.class));
        doReturn(reply(REJECT), reply(REJECT), reply(APPROVE)).when(model).call(any(Prompt.class));
        String body = postQuestion("text/event-stream");
        assertThat(body).doesNotContain("Unverified", "Still wrong", "Include evaporation");
        var json = JsonMapper.builder().build();
        var events = body.lines().filter(line -> line.startsWith("data:"))
                .map(line -> json.readValue(line.substring(5), ChatStream.Event.class)).toList();
        assertThat(events.stream().filter(e -> e.type().equals("status")).map(ChatStream.Event::text))
                .containsExactly("GENERATING", "WRITING", "REVIEWING", "REVISING", "REVIEWING", "REVISING", "REVIEWING");
        var deltas = events.stream().filter(e -> e.type().equals("delta")).toList();
        assertThat(deltas.size()).isGreaterThan(1);
        assertThat(deltas.stream().map(ChatStream.Event::text).collect(Collectors.joining())).isEqualTo(approved);
        assertThat(events.getLast().type()).isEqualTo("done");
        assertThat(events.getLast().conversationId()).isNotNull();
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
        doReturn(Flux.just(reply("Attempt 1")), Flux.just(reply("Attempt 2")), Flux.just(reply("Attempt 3")))
                .when(model).stream(any(Prompt.class));
        doReturn(reply(REJECT)).when(model).call(any(Prompt.class));
        assertThat(response()).containsExactly(ResponseEvaluator.FALLBACK);
        verify(model, times(3)).stream(any(Prompt.class));
        verify(model, times(3)).call(any(Prompt.class));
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
    void reportsReviewTimeoutWithoutSavingOrDisclosingTheDraft() {
        doThrow(new RuntimeException(new TimeoutException("private timeout detail"))).when(model).call(any(Prompt.class));
        var reply = service.ask(QUESTION, "test", null).block(Duration.ofSeconds(5));
        assertThat(reply.text()).contains("too long").doesNotContain("Unverified", "private timeout detail");
        assertThat(reply.conversationId()).isNull();
    }

    @Test
    void reportsRateLimitsWithoutRetryingOrReviewing() {
        doThrow(new ClientException(429, "RESOURCE_EXHAUSTED", "private quota detail"))
                .when(model).stream(any(Prompt.class));
        var reply = service.ask(QUESTION, "test", null).block(Duration.ofSeconds(5));
        assertThat(reply.text()).contains("request limit").doesNotContain("private quota detail");
        assertThat(reply.conversationId()).isNull();
        verify(model).stream(any(Prompt.class));
        verify(model, never()).call(any(Prompt.class));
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
}
