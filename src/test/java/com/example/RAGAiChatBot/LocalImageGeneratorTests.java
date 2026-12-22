package com.example.RAGAiChatBot;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalImageGeneratorTests {
    @TempDir Path home;

    @Test
    void missingModelFailsLocallyWithInstallationInstructions() throws IOException {
        var generator = new LocalImageGenerator(home);
        assertThatThrownBy(() -> generator.generate("Private prompt"))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure -> {
                    assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(failure.getReason()).contains("setup-local-image.sh").doesNotContain("Private prompt");
                });
    }

    @Test
    @EnabledOnOs({OS.MAC, OS.LINUX})
    void runsOfflineAndDiscardsRejectedOutputBeforeAcceptingAnotherPrompt() throws IOException {
        // Stand in for the local Python process so this test needs neither weights nor a GPU.
        for (String file : List.of("model/tokenizer/tokenizer.json", "model/vae/0.safetensors",
                "model/text_encoder/0.safetensors", "model/text_encoder/1.safetensors",
                "model/transformer/0.safetensors", "model/transformer/1.safetensors",
                "safety/model.safetensors", "safety/config.json", "safety/preprocessor_config.json")) {
            var path = home.resolve(file);
            Files.createDirectories(path.getParent());
            Files.createFile(path);
        }
        var python = Files.createDirectories(home.resolve("venv/bin")).resolve("python");
        Files.writeString(python, """
                #!/bin/sh
                set -eu
                test "$HF_HUB_OFFLINE" = 1
                test "$HF_HUB_DISABLE_TELEMETRY" = 1
                test -z "${GEMINI_API_KEY:-}${HF_TOKEN:-}"
                test "$#" = 4
                cat > "$4"
                if grep -q reject "$4"; then exit 42; fi
                """);
        assertThat(python.toFile().setExecutable(true)).isTrue();
        var generator = new LocalImageGenerator(home);
        assertThatThrownBy(() -> generator.generate("reject"))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure ->
                        assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        assertThat(generator.generate("A lake")).isEqualTo("A lake".getBytes(StandardCharsets.UTF_8));
    }
}
