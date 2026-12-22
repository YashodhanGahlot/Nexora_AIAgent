package com.example.RAGAiChatBot;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.example.RAGAiChatBot.ModelJson.STRICT_JSON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class CloudflareImageGeneratorTests {
    private static final String ACCOUNT = "a".repeat(32);
    private static final String TOKEN = "synthetic-cloudflare-token";
    private static final String PROMPT = "Watercolor of a lake.\nSubject: \"सूरज\"";
    private final GeminiImageModerator moderator = mock(GeminiImageModerator.class);
    private final AtomicInteger requests = new AtomicInteger();
    private HttpServer server;
    private String origin;
    private CloudflareImageGenerator generator;
    private volatile String method, path, authorization, contentType, body;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        origin = "http://127.0.0.1:" + server.getAddress().getPort();
        generator = new CloudflareImageGenerator(ACCOUNT, TOKEN, moderator, origin, Duration.ofSeconds(4));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void respond(int status, String payload) {
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.incrementAndGet();
                method = exchange.getRequestMethod();
                path = exchange.getRequestURI().getRawPath();
                authorization = exchange.getRequestHeaders().getFirst("Authorization");
                contentType = exchange.getRequestHeaders().getFirst("Content-Type");
                body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
    }

    private String image(String format) throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(7, 4, BufferedImage.TYPE_INT_RGB), format, bytes);
        bytes.write("private metadata".getBytes(StandardCharsets.UTF_8));
        return """
                {"success":true,"result":{"image":"%s"},"errors":[],"messages":[]}
                """.formatted(Base64.getEncoder().encodeToString(bytes.toByteArray()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"jpeg", "png"})
    void submitsOnlyTheStyledPromptAndScreensTheExactReturnedFile(String format) throws Exception {
        respond(200, image(format));
        byte[] result = generator.generate(PROMPT);
        assertThat(method).isEqualTo("POST");
        assertThat(path).isEqualTo("/client/v4/accounts/" + ACCOUNT + "/ai/run/@cf/black-forest-labs/flux-1-schnell");
        assertThat(authorization).isEqualTo("Bearer " + TOKEN);
        assertThat(contentType).startsWith("application/json");
        var sent = STRICT_JSON.readTree(body);
        assertThat(sent.size()).isOne();
        assertThat(sent.path("prompt").asString()).isEqualTo(PROMPT);
        assertThat(ImageIO.read(new ByteArrayInputStream(result)).getWidth()).isEqualTo(7);
        assertThat(new String(result, StandardCharsets.ISO_8859_1)).doesNotContain("private metadata");
        verify(moderator).check(result, "image/" + format);
    }

    @Test
    void requiresCredentialsBeforeMakingAnyRequests() {
        assertThrows(IllegalStateException.class, () -> new CloudflareImageGenerator(ACCOUNT, "", moderator));
        var error = assertThrows(IllegalStateException.class,
                () -> new CloudflareImageGenerator("invalid/account", TOKEN, moderator));
        assertThat(error.getMessage()).doesNotContain(TOKEN);
    }

    @Test
    void rejectsAValidImageInsideAnErrorEnvelope() throws Exception {
        respond(200, image("png").replace("\"success\":true", "\"success\":false"));
        assertFailure(502);
        verifyNoInteractions(moderator);
    }

    @Test
    void doesNotReturnAnUnapprovedImage() throws Exception {
        respond(200, image("jpeg"));
        doThrow(new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT)).when(moderator).check(any(), any());
        assertFailure(422);
        assertThat(requests.get()).isOne();
    }

    @ParameterizedTest
    @CsvSource({"401,503", "403,503", "429,429", "408,504", "504,504", "500,502", "503,503"})
    void mapsProviderErrorsWithoutRetryingOrEchoingDiagnostics(int provider, int expected) {
        respond(provider, "private error " + TOKEN);
        assertFailure(expected);
        assertThat(requests.get()).isOne();
        verifyNoInteractions(moderator);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not JSON", "{}", "{\"success\":false,\"result\":{\"image\":\"AQID\"}}",
            "{\"success\":true,\"result\":{\"image\":\"!!!\"}}", "{\"success\":true,\"result\":{\"image\":\"/9j/AA==\"}}",
            "{\"success\":true,\"result\":{\"image\":\"PGh0bWw+\"}}"})
    void rejectsMalformedResultsBeforeModeration(String payload) {
        respond(200, payload);
        assertFailure(502);
        verifyNoInteractions(moderator);
    }

    @Test
    void checksTheStyledPromptLengthBeforeSending() throws Exception {
        respond(200, image("png"));
        var prompt = "a".repeat(2048);
        assertThat(assertThrows(ResponseStatusException.class, () -> generator.generate(prompt + "b"))
                .getStatusCode().value()).isEqualTo(422);
        assertThat(requests.get()).isZero();
        generator.generate(prompt);
        assertThat(requests.get()).isOne();
    }

    @Test
    void timesOutWithoutReturningAnyPixels() {
        var release = new CountDownLatch(1);
        server.createContext("/", exchange -> {
            try (exchange) {
                release.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        generator = new CloudflareImageGenerator(ACCOUNT, TOKEN, moderator, origin, Duration.ofMillis(150));
        try {
            assertFailure(504);
            verifyNoInteractions(moderator);
        } finally {
            release.countDown();
        }
    }

    private void assertFailure(int status) {
        var failure = assertThrows(ResponseStatusException.class, () -> generator.generate(PROMPT));
        assertThat(failure.getStatusCode().value()).isEqualTo(status);
        assertThat(failure.getMessage()).doesNotContain(PROMPT, TOKEN, "private error");
    }
}
