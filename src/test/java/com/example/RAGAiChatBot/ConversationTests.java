package com.example.RAGAiChatBot;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;

@SpringBootTest(properties = "server.address=127.0.0.1", webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ConversationTests {
    private static final String HEADER = "X-Conversation-Id";
    private static final String APPROVE = "{\"approved\":true,\"feedback\":\"\"}";
    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient browser = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    private final List<Prompt> answers = new ArrayList<>();
    private final List<String> reviews = new ArrayList<>();
    private final List<String> summaries = new ArrayList<>();
    private String summary = "The user likes mountains.";

    @LocalServerPort int port;
    @MockitoSpyBean GoogleGenAiChatModel model;
    @Autowired ConversationSummaryRepository repository;
    @Autowired ConversationMemory memory;

    @BeforeEach
    void simulateModel() {
        doAnswer(call -> {
            Prompt prompt = call.getArgument(0);
            answers.add(prompt);
            return Flux.just(reply("Answer " + answers.size()));
        }).when(model).stream(any(Prompt.class));
        doAnswer(call -> {
            Prompt prompt = call.getArgument(0);
            String data = prompt.getUserMessage().getText();
            if (prompt.getSystemMessage().getText().contains("Update the earlier summary")) {
                summaries.add(data);
                if (summary == null) throw new IllegalStateException("Unavailable");
                return reply(summary);
            }
            reviews.add(data);
            return reply(APPROVE);
        }).when(model).call(any(Prompt.class));
    }

    @AfterEach
    void closeBrowser() {
        browser.close();
    }

    @Test
    void persistsBothMessagesAndUsesOnlyTheSelectedConversation() throws Exception {
        var response = post(browser, null, "Plan a trip to Pune.");
        String id = id(response);
        assertThat(response.headers().firstValue("set-cookie").orElseThrow()).contains("HttpOnly", "SameSite=Strict");
        assertThat(id(post(browser, id, "How do I get there?"))).isEqualTo(id);
        assertThat(answers.get(1).getInstructions()).hasSize(4);
        assertThat(answers.get(1).getInstructions().get(1).getText()).contains("Pune");
        assertThat(answers.get(1).getInstructions().get(2).getText()).contains("Answer 1");
        assertThat(answers.get(1).getUserMessage().getText()).isEqualTo("How do I get there?");
        assertThat(reviews.get(1)).contains("Pune", "Answer 1", "How do I get there?");

        var history = get(browser, "/" + id);
        assertThat(history.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(history.body()).doesNotContain("ownerHash", "thread", "summary");
        var turns = json.readTree(history.body());
        assertThat(turns.size()).isEqualTo(2);
        var first = turns.get(0);
        assertThat(first.get("userMessage").asString()).isEqualTo("Plan a trip to Pune.");
        assertThat(first.get("assistantMessage").asString()).isEqualTo("Answer 1");
        assertThat(first.get("userMessageId")).isNotEqualTo(first.get("assistantMessageId"));
        assertThat(Instant.parse(first.get("sentAt").asString()))
                .isBeforeOrEqualTo(Instant.parse(first.get("answeredAt").asString()));
        assertThat(json.readTree(get(browser, "/" + id + "?beforeTurn=2").body()).size()).isOne();
        assertThat(id(post(browser, null, "Another topic"))).isNotEqualTo(id);
        assertThat(answers.getLast().getInstructions()).hasSize(2);
        assertThat(json.readTree(get(browser, "").body()).size()).isEqualTo(2);
    }

    @Test
    void anotherBrowserCannotReadOrContinueAConversationEvenWithItsId() throws Exception {
        String id = id(post(browser, null, "Tell me a story."));
        try (var stranger = HttpClient.newHttpClient()) {
            assertThat(get(stranger, "").body()).isEqualTo("[]");
            assertThat(get(stranger, "/" + id).statusCode()).isEqualTo(404);
            assertThat(post(stranger, id, "Repeat that").statusCode()).isEqualTo(404);
        }
        assertThat(answers).hasSize(1);
    }

    @Test
    void blockedInputAndUnverifiedAnswersNeverEnterMemory() throws Exception {
        assertThat(post(browser, null, "My password is private-example").headers().firstValue(HEADER)).isEmpty();
        assertThat(post(browser, null, "Please remember test-gemini-key").headers().firstValue(HEADER)).isEmpty();
        assertThat(answers).isEmpty();
        doReturn(Flux.just(reply("password=private-example"))).when(model).stream(any(Prompt.class));
        assertThat(post(browser, null, "Tell me a story.").body()).isEqualTo(ResponseEvaluator.FALLBACK);
        assertThat(get(browser, "").body()).isEqualTo("[]");
        assertThat(reviews).isEmpty();
    }

    @Test
    void savesOnlyApprovedRevisionsAndUsesContextForRewrites() throws Exception {
        String id = id(post(browser, null, "My favourite colour is blue."));
        doReturn(reply("{\"approved\":false,\"feedback\":\"Use their colour.\"}"),
                reply("The sea is blue."), reply(APPROVE)).when(model).call(any(Prompt.class));
        var response = post(browser, id, "Use it in a sentence.");
        assertThat(response.body()).isEqualTo("The sea is blue.");
        assertThat(get(browser, "/" + id).body()).contains("The sea is blue.").doesNotContain("Answer 2", "Use their colour.");
    }

    @Test
    void rollsUpOnlyNewTurnsAndPreservesTheFullTranscript() throws Exception {
        String id = null;
        for (int i = 1; i <= 8; i++) id = id(post(browser, id, "Question " + i));
        assertThat(summaries).hasSize(2);
        assertThat(summaries.getFirst()).contains("Question 1", "Answer 4");
        assertThat(summaries.getLast()).contains(summary, "Question 5", "Answer 8").doesNotContain("Question 4");
        var fifth = answers.get(4);
        assertThat(fifth.getInstructions()).hasSize(4);
        assertThat(fifth.getInstructions().get(1).getText()).contains(summary, "Question 4");
        assertThat(reviews.get(4)).contains(summary, "Question 4").doesNotContain("Question 1");
        var saved = repository.findById(UUID.fromString(id)).orElseThrow();
        assertThat(saved.getSummary()).isEqualTo(summary);
        assertThat(saved.getSummarizedThrough()).isEqualTo(8);
        assertThat(saved.getSummarizedAt()).isNotNull();
        assertThat(json.readTree(get(browser, "/" + id).body()).size()).isEqualTo(8);
    }

    @Test
    void retriesFailedOrUnsafeBatchesWithoutDiscardingAnyMessages() throws Exception {
        String id = null;
        summary = null;
        for (int i = 1; i <= 4; i++) id = id(post(browser, id, "Query " + i));
        summary = "password=unsafe-summary";
        assertThat(id(post(browser, id, "Query 5"))).isEqualTo(id);
        assertThat(repository.findById(UUID.fromString(id)).orElseThrow().getSummary()).isEmpty();
        summary = "Planning a trip.";
        assertThat(id(post(browser, id, "Query 6"))).isEqualTo(id);
        assertThat(summaries).hasSize(3).allMatch(text -> text.contains("Query 1") && !text.contains("Query 5"));
        assertThat(reviews.getLast()).doesNotContain("unsafe-summary");
        assertThat(repository.findById(UUID.fromString(id)).orElseThrow().getSummarizedThrough()).isEqualTo(4);
    }

    @Test
    void refusesStaleConcurrentWritesWithoutInsertingPartialTurns() {
        String owner = UUID.randomUUID().toString();
        var thread = memory.append(new ConversationSummary(owner, "Hello", Instant.now()), "Hello", Instant.now(), "Hi!");
        var stale = memory.thread(owner, thread.getId());
        memory.append(thread, "Next", Instant.now(), "Done");
        assertThatThrownBy(() -> memory.append(stale, "Stale", Instant.now(), "Outdated"))
                .isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(memory.history(owner, thread.getId(), 100)).extracting(Conversation::getUserMessage)
                .containsExactly("Hello", "Next");
    }

    private String id(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(200);
        return UUID.fromString(response.headers().firstValue(HEADER).orElseThrow()).toString();
    }

    private HttpResponse<String> post(HttpClient client, String id, String question) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/chat"))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "text/plain;charset=UTF-8")
                .header("Accept", "text/plain").POST(HttpRequest.BodyPublishers.ofString(question));
        if (id != null) request.header(HEADER, id);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(HttpClient client, String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/conversations" + path))
                .timeout(Duration.ofSeconds(10)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static ChatResponse reply(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }
}
