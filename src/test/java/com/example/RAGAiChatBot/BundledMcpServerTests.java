package com.example.RAGAiChatBot;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class BundledMcpServerTests {
    @Test
    void identifiesAMissingServerJar() throws IOException {
        try (var server = new BundledMcpServer(new ClassPathResource("mcp/missing.jar"))) {
            assertThatThrownBy(server::start).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("mcp/missing.jar");
        }
    }

    @Test
    void reportsEarlyExitOfAnInvalidServerJar() throws IOException {
        try (var server = new BundledMcpServer(new ByteArrayResource(new byte[]{1, 2, 3}))) {
            assertThatThrownBy(server::start).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("exited during startup with code");
        }
    }

    @Test
    void reportsTheListenerDeadline() {
        var child = mock(Process.class);
        assertThatThrownBy(() -> BundledMcpServer.awaitListener(child, 12345, Duration.ZERO))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("did not listen on 127.0.0.1:12345");
    }
}
