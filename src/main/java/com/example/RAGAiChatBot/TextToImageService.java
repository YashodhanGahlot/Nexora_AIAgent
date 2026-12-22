package com.example.RAGAiChatBot;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.Set;

@Service
public record TextToImageService(MediaGuardrails guardrails, MediaToolsClient tools, LocalImageGenerator images) {

    private static final Set<String> STYLES = Set.of("auto", "watercolor", "photography", "illustration", "pixel-art");
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};

    public record Image(byte[] bytes, MediaType type) {}

    public Image generate(String prompt, String style) {
        guardrails.checkImagePrompt(prompt);
        if (!STYLES.contains(style)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported image style.");
        }
        String prepared = tools.imagePrompt(prompt, style);
        guardrails.checkPreparedImagePrompt(prepared);
        byte[] data = images.generate(prepared);
        if (data.length > PNG.length && Arrays.equals(data, 0, PNG.length, PNG, 0, PNG.length)) {
            return new Image(data, MediaType.IMAGE_PNG);
        }
        if (data.length > 3 && data[0] == (byte) 0xff && data[1] == (byte) 0xd8 && data[2] == (byte) 0xff) {
            return new Image(data, MediaType.IMAGE_JPEG);
        }
        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Invalid image response.");
    }
}
