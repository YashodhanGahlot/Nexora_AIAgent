package com.example.RAGAiChatBot;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Base64;
import java.util.Map;
import java.util.Set;

/** Each media endpoint fixes its own tool, independent of chat routing. */
@Component
record MediaToolsClient(McpToolClient client) {
    static final int AUDIO_HEADER_BYTES = 4096;
    private static final Set<String> AUDIO_TYPES = Set.of("audio/wav", "audio/mp3", "audio/flac",
            "audio/ogg", "audio/webm", "audio/m4a");

    String imagePrompt(String prompt, String style) {
        var request = new CallToolRequest("prepare_image_prompt", Map.of("prompt", prompt, "style", style));
        return client.call(request, "Unsupported prompt or image style.");
    }

    String audioType(byte[] header) {
        if (header.length > AUDIO_HEADER_BYTES) throw new IllegalArgumentException("Audio header too long");
        var request = new CallToolRequest("detect_audio_type", Map.of("header", Base64.getEncoder().encodeToString(header)));
        String type = client.call(request, "Unsupported audio. Use WAV, MP3, FLAC, Ogg, M4A or WebM/Opus.");
        if (!AUDIO_TYPES.contains(type)) throw invalidResult();
        return type;
    }

    byte[] renderPdf(String text) {
        var request = new CallToolRequest("render_pdf", Map.of("text", text));
        String result = client.call(request, "Cannot render this text with the PDF font.");
        try {
            byte[] bytes = Base64.getDecoder().decode(result);
            if (bytes.length < 5 || bytes[0] != '%' || bytes[1] != 'P' || bytes[2] != 'D'
                    || bytes[3] != 'F' || bytes[4] != '-') throw invalidResult();
            return bytes;
        } catch (IllegalArgumentException e) {
            throw invalidResult();
        }
    }

    private static ResponseStatusException invalidResult() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Invalid media tool response.");
    }
}
