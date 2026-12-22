package com.example.RAGAiChatBot;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name = "nexora.media.image-provider", havingValue = "mflux", matchIfMissing = true)
class LocalImageGenerator implements ImageGenerator {

    private static final Logger log = LoggerFactory.getLogger(LocalImageGenerator.class);
    private static final int UNSAFE_IMAGE = 42;
    private static final List<String> REQUIRED_FILES = List.of(
            "model/tokenizer/tokenizer.json",
            "model/text_encoder/0.safetensors", "model/text_encoder/1.safetensors",
            "model/transformer/0.safetensors", "model/transformer/1.safetensors",
            "model/vae/0.safetensors",
            "safety/config.json", "safety/preprocessor_config.json", "safety/model.safetensors");
    private final Semaphore gpu = new Semaphore(1);
    private final Path home;
    private final String worker;

    LocalImageGenerator(@Value("${nexora.media.image-home}") Path home) throws IOException {
        this.home = home.toAbsolutePath();
        this.worker = new ClassPathResource("image/generate.py").getContentAsString(StandardCharsets.UTF_8);
    }

    @Override
    public byte[] generate(String prompt) {
        Path python = home.resolve("venv/bin/python");
        if (!Files.isExecutable(python) || !REQUIRED_FILES.stream().map(home::resolve).allMatch(Files::isRegularFile)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Local image files are missing. Run bash scripts/setup-local-image.sh on the Mac.");
        }
        if (!gpu.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "The Mac is creating another image. Wait for it to finish and try again.");
        }
        long start = System.nanoTime();
        Path output = null;
        Process process = null;
        try {
            output = Files.createTempFile("nexora-", ".png");
            var builder = new ProcessBuilder(python.toString(), "-I", "-c", worker, output.toString())
                    .directory(home.toFile())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD);
            // Do not pass API keys, database settings, or prompt text in the process environment or arguments.
            var env = builder.environment();
            env.clear();
            env.put("HOME", home.toString());
            env.put("PATH", "/usr/bin:/bin");
            env.put("HF_HOME", home.resolve("hf").toString());
            env.put("HF_HUB_OFFLINE", "1");
            env.put("HF_HUB_DISABLE_IMPLICIT_TOKEN", "1");
            env.put("HF_HUB_DISABLE_TELEMETRY", "1");
            process = builder.start();
            try (var stdin = process.getOutputStream()) {
                stdin.write(prompt.getBytes(StandardCharsets.UTF_8));
            }
            if (!process.waitFor(180, TimeUnit.SECONDS)) {
                throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "Local image generation timed out.");
            }
            log.info("event=model modality=IMAGE model=z-image-turbo provider=local exitCode={} durationMs={}",
                    process.exitValue(), Duration.ofNanos(System.nanoTime() - start).toMillis());
            if (process.exitValue() == UNSAFE_IMAGE) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
                        "The generated image failed the safety check. Try another description.");
            }
            if (process.exitValue() != 0) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        "The local image model could not run. Check its installation and available memory.");
            }
            return Files.readAllBytes(output);
        } catch (IOException e) {
            log.warn("event=image_io_failure type={}", e.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Could not run the local image model.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Image creation interrupted.");
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
            gpu.release();
            try {
                if (output != null) Files.deleteIfExists(output);
            } catch (IOException e) {
                log.warn("event=image_cleanup_failure type={}", e.getClass().getSimpleName());
            }
        }
    }
}
