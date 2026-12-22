package com.example.RAGAiChatBot;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

import static com.example.RAGAiChatBot.ModelJson.STRICT_JSON;

@Component
@ConditionalOnProperty(name = "nexora.media.image-provider", havingValue = "cloudflare")
final class CloudflareImageGenerator implements ImageGenerator {
    private static final Logger log = LoggerFactory.getLogger(CloudflareImageGenerator.class);
    private static final String MODEL = "@cf/black-forest-labs/flux-1-schnell";
    private static final int MAX_RESPONSE_BYTES = 12 * 1024 * 1024;
    private static final long MAX_PIXELS = 2048L * 2048;
    private final RestClient api;
    private final GeminiImageModerator moderator;

    @Autowired
    CloudflareImageGenerator(@Value("${CLOUDFLARE_ACCOUNT_ID:}") String account,
                             @Value("${CLOUDFLARE_API_TOKEN:}") String token, GeminiImageModerator moderator) {
        this(account, token, moderator, "https://api.cloudflare.com", Duration.ofSeconds(60));
    }

    CloudflareImageGenerator(String account, String token, GeminiImageModerator moderator, String origin, Duration timeout) {
        if (!account.matches("[0-9a-fA-F]{32}") || !token.matches("[!-~]+")) {
            throw new IllegalStateException("Cloudflare requires a valid CLOUDFLARE_ACCOUNT_ID and CLOUDFLARE_API_TOKEN.");
        }
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        var requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(timeout);
        this.api = RestClient.builder().requestFactory(requests)
                .baseUrl(origin + "/client/v4/accounts/" + account + "/ai/run/" + MODEL)
                .defaultHeaders(headers -> headers.setBearerAuth(token)).build();
        this.moderator = moderator;
    }

    @Override
    public byte[] generate(String preparedPrompt) {
        if (preparedPrompt.isBlank() || preparedPrompt.codePointCount(0, preparedPrompt.length()) > 2048) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
                    "The styled prompt must fit within 2,048 characters. Try a shorter description.");
        }
        long start = System.nanoTime();
        byte[] response;
        try {
            response = api.post().contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                    .body(Map.of("prompt", preparedPrompt))
                    .exchange((request, result) -> {
                        int status = result.getStatusCode().value();
                        log.info("event=model modality=IMAGE provider=cloudflare model={} status={} durationMs={}",
                                MODEL, status, Duration.ofNanos(System.nanoTime() - start).toMillis());
                        if (status != 200) throw providerFailure(status);
                        return result.getBody().readNBytes(MAX_RESPONSE_BYTES + 1);
                    });
        } catch (RestClientException error) {
            log.warn("event=image_request_failed provider=cloudflare type={}", error.getClass().getSimpleName());
            if (error.contains(HttpTimeoutException.class)) throw providerFailure(504);
            throw providerFailure(503);
        }
        return screen(decode(response));
    }

    private static byte[] decode(byte[] response) {
        if (response == null || response.length > MAX_RESPONSE_BYTES) throw invalidImage();
        try {
            var envelope = STRICT_JSON.readTree(response);
            var success = envelope.path("success");
            var image = envelope.path("result").path("image");
            var errors = envelope.path("errors");
            if (!success.isBoolean() || !success.booleanValue() || !image.isString()
                    || (!errors.isMissingNode() && (!errors.isArray() || !errors.isEmpty()))) throw invalidImage();
            return Base64.getDecoder().decode(image.asString());
        } catch (JacksonException | IllegalArgumentException invalid) {
            throw invalidImage();
        }
    }

    private byte[] screen(byte[] bytes) {
        // Bound decoded pixels and discard metadata. Review exactly the file that will be saved.
        String format;
        byte[] clean;
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw invalidImage();
            var reader = readers.next();
            try {
                format = reader.getFormatName();
                if (!format.equalsIgnoreCase("JPEG") && !format.equalsIgnoreCase("PNG")) throw invalidImage();
                reader.setInput(stream, true, true);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > MAX_PIXELS) throw invalidImage();
                var output = new ByteArrayOutputStream();
                if (!ImageIO.write(reader.read(0), format, output)) throw invalidImage();
                clean = output.toByteArray();
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException invalid) {
            throw invalidImage();
        }
        moderator.check(clean, format.equalsIgnoreCase("PNG") ? "image/png" : "image/jpeg");
        return clean;
    }

    private static ResponseStatusException invalidImage() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Invalid image response.");
    }

    private static ResponseStatusException providerFailure(int status) {
        return switch (status) {
            case 429 -> new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Image generation is rate limited. Please try again later.");
            case 408, 504, 524 -> new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "Image generation timed out.");
            case 401, 403, 503 -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Image generation is unavailable. Please try again later.");
            default -> new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Image generation failed. Please retry.");
        };
    }
}
