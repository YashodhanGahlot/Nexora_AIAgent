package com.example.RAGAiChatBot;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Set;

/** Only the media services can select these operations. Chat never receives tool callbacks. */
@Component
class MediaToolsClient implements AutoCloseable {

    static final int AUDIO_HEADER_BYTES = 4096;
    private static final Logger log = LoggerFactory.getLogger(MediaToolsClient.class);
    private static final Set<String> AUDIO_TYPES = Set.of("audio/wav", "audio/mp3", "audio/flac",
            "audio/ogg", "audio/webm", "audio/m4a");

    private final McpSyncClient client;

    MediaToolsClient(@Value("${nexora.media.mcp-url}") String url) {
        var transport = HttpClientStreamableHttpTransport.builder(url).endpoint("/mcp").build();
        // The SDK initializes the connection on first use.
        client = McpClient.sync(transport).initializationTimeout(Duration.ofSeconds(5))
                .requestTimeout(Duration.ofSeconds(15)).build();
    }

    String imagePrompt(String prompt, String style) {
        return call("prepare_image_prompt", Map.of("prompt", prompt, "style", style),
                "Unsupported prompt or image style.");
    }

    String audioType(byte[] header) {
        if (header.length > AUDIO_HEADER_BYTES) throw new IllegalArgumentException("Audio header too long");
        String type = call("detect_audio_type", Map.of("header", Base64.getEncoder().encodeToString(header)),
                "Unsupported audio. Use WAV, MP3, FLAC, Ogg, M4A or WebM/Opus.");
        if (!AUDIO_TYPES.contains(type)) throw invalidResult();
        return type;
    }

    byte[] renderPdf(String text) {
        String result = call("render_pdf", Map.of("text", text), "Cannot render this text with the PDF font.");
        try {
            byte[] bytes = Base64.getDecoder().decode(result);
            if (bytes.length < 5 || bytes[0] != '%' || bytes[1] != 'P' || bytes[2] != 'D'
                    || bytes[3] != 'F' || bytes[4] != '-') throw invalidResult();
            return bytes;
        } catch (IllegalArgumentException e) {
            throw invalidResult();
        }
    }

    private String call(String name, Map<String, Object> args, String rejection) {
        long start = System.nanoTime();
        CallToolResult result;
        try {
            result = client.callTool(new CallToolRequest(name, args));
        } catch (RuntimeException e) {
            log.warn("event=tool tool={} status=unavailable type={}", name, e.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Media tools are unavailable. Please retry.");
        }
        boolean failed = Boolean.TRUE.equals(result.isError());
        log.info("event=tool tool={} status={} durationMs={}", name, failed ? "rejected" : "ok",
                Duration.ofNanos(System.nanoTime() - start).toMillis());
        if (failed) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, rejection);
        if (result.content().size() != 1 || !(result.content().getFirst() instanceof TextContent value)
                || value.text().isBlank()) throw invalidResult();
        return value.text();
    }

    private static ResponseStatusException invalidResult() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Invalid media tool response.");
    }

    @Override
    public void close() {
        client.closeGracefully();
    }
}
