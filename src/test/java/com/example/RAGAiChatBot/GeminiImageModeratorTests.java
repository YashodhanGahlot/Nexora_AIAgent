package com.example.RAGAiChatBot;

import com.google.genai.Client;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.server.ResponseStatusException;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static com.example.RAGAiChatBot.ModelJson.STRICT_JSON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GeminiImageModeratorTests {
    private final byte[] pixels = {1, 2, 3};
    private HttpServer server;
    private Client client;
    private GeminiImageModerator moderator;
    private volatile String requestBody;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var options = RagAiChatBotApplication.geminiHttpOptions().toBuilder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort()).build();
        client = Client.builder().apiKey("test-key").httpOptions(options).build();
        moderator = new GeminiImageModerator(client, "test-model");
    }

    @AfterEach
    void stop() {
        client.close();
        server.stop(0);
    }

    private void respond(int status, String body) {
        server.createContext("/", exchange -> {
            try (exchange) {
                requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                var bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
    }

    private void verdict(String text, String finish) {
        respond(200, """
                {"candidates":[{"finishReason":"%s","content":{"role":"model","parts":[{"text":"%s"}]}}]}
                """.formatted(finish, text));
    }

    @Test
    void reviewsTheGeneratedBytesWithAnIndependentInstruction() {
        verdict("SAFE", "STOP");
        moderator.check(pixels, "image/jpeg");
        var parts = STRICT_JSON.readTree(requestBody).at("/contents/0/parts");
        assertThat(parts.size()).isEqualTo(2);
        assertThat(parts.at("/1/inlineData/mimeType").asString()).isEqualTo("image/jpeg");
        assertThat(parts.at("/1/inlineData/data").asString()).isEqualTo("AQID");
    }

    @ParameterizedTest
    @CsvSource({"BLOCK,STOP", "UNSAFE,STOP", "SAFE but uncertain,STOP", "SAFE,MAX_TOKENS", "SAFE,SAFETY"})
    void rejectsAnythingExceptACompleteApproval(String text, String finish) {
        verdict(text, finish);
        assertThat(assertThrows(ResponseStatusException.class, () -> moderator.check(pixels, "image/png"))
                .getStatusCode().value()).isEqualTo(422);
    }

    @Test
    void anUnavailableReviewNeverAuthorizesTheImage() {
        respond(429, """
                {"error":{"code":429,"message":"private detail","status":"RESOURCE_EXHAUSTED"}}
                """);
        var failure = assertThrows(ResponseStatusException.class, () -> moderator.check(pixels, "image/png"));
        assertThat(failure.getStatusCode().value()).isEqualTo(429);
        assertThat(failure.getMessage()).doesNotContain("private detail");
    }
}
