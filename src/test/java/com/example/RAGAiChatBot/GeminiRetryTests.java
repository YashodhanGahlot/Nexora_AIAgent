package com.example.RAGAiChatBot;

import com.google.genai.Client;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.server.ResponseStatusException;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeminiRetryTests {

    @ParameterizedTest
    @CsvSource({"429, 1, 429", "403, 1, 502", "503, 2, 502"})
    void limitsAttemptsAndKeepsProviderErrorsPrivate(int providerStatus, int expectedCalls, int clientStatus)
            throws Exception {
        var calls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                exchange.getRequestBody().readAllBytes();
                byte[] error = """
                        {"error":{"code":%d,"message":"private provider detail","status":"UNKNOWN"}}
                        """.formatted(providerStatus).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(providerStatus, error.length);
                exchange.getResponseBody().write(error);
            }
        });
        server.start();
        var options = RagAiChatBotApplication.geminiHttpOptions().toBuilder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort()).build();
        try (var client = Client.builder().apiKey("test-key").httpOptions(options).build()) {
            var media = new GeminiMedia(client, "test-model");
            assertThatThrownBy(() -> media.transcribe(new byte[32], "audio/wav"))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                        assertThat(e.getStatusCode().value()).isEqualTo(clientStatus);
                        assertThat(e.getMessage()).doesNotContain("private provider detail");
                    });
            assertThat(calls.get()).isEqualTo(expectedCalls);
        } finally {
            server.stop(0);
        }
    }
}
