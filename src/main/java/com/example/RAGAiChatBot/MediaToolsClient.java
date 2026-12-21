package com.example.RAGAiChatBot;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Base64;
import java.util.Set;

/** Typed encoders and decoders for the media endpoints. */
@Component
record MediaToolsClient(McpToolRouter router) {
    static final int AUDIO_HEADER_BYTES = 4096;
    private static final Set<String> AUDIO_TYPES = Set.of("audio/wav", "audio/mp3", "audio/flac",
            "audio/ogg", "audio/webm", "audio/m4a");

    String imagePrompt(String prompt, String style) {
        return router.prepareImage(prompt, style);
    }

    String audioType(byte[] header) {
        if (header.length > AUDIO_HEADER_BYTES) throw new IllegalArgumentException("Audio header too long");
        String type = router.detectAudio(Base64.getEncoder().encodeToString(header));
        if (!AUDIO_TYPES.contains(type)) throw invalidResult();
        return type;
    }

    byte[] renderPdf(String text) {
        String result = router.renderPdf(text);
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
