package com.example.RAGAiChatBot;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.text.Normalizer;
import java.util.regex.Pattern;

@Component
record MediaGuardrails(InputGuardrails input, OutputGuardrails output) {

    private static final Pattern EXPLICIT = Pattern.compile(
            "(?iu)\\b(?:nsfw|nudes?|nudity|naked|porn\\w*|sexual(?:ly|ized)?|erotic\\w*|explicit sex|undressed|topless)\\b");

    void checkImagePrompt(String prompt) {
        checkInput(prompt);
        checkExplicit(prompt);
    }

    // The style instructions added by MCP can extend a valid 2,000-character prompt.
    void checkPreparedImagePrompt(String prompt) {
        if (prompt == null || prompt.length() > 2200 || !input.safeSource(prompt) || output.blocks(prompt)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
                    "The prepared image prompt failed the safety checks.");
        }
        checkExplicit(prompt);
    }

    private void checkExplicit(String prompt) {
        String normalized = Normalizer.normalize(prompt, Normalizer.Form.NFKC).replaceAll("\\p{Cf}", "");
        if (EXPLICIT.matcher(normalized).find()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
                    "Please describe a non-explicit image.");
        }
    }

    void checkInput(String text) {
        input.rejectionFor(text).ifPresent(reason -> {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
        });
        if (output.blocks(text)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Remove sensitive information and try again.");
        }
    }

    void checkTranscript(String text) {
        if (input.rejectionFor(text).isPresent() || output.blocks(text)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
                    "The transcript failed the safety or length checks.");
        }
    }
}
