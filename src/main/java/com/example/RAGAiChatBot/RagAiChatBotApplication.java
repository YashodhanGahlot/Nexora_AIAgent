package com.example.RAGAiChatBot;

import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import org.springframework.ai.model.google.genai.autoconfigure.chat.GoogleGenAiConnectionProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

import java.time.Duration;

@SpringBootApplication
public class RagAiChatBotApplication {

    public static void main(String[] args) {
        SpringApplication.run(RagAiChatBotApplication.class, args);
    }

    @Bean(destroyMethod = "closeGracefully")
    McpSyncClient mcpClient(@Value("${nexora.media.mcp-url}") String url) {
        var transport = HttpClientStreamableHttpTransport.builder(url).endpoint("/mcp").build();
        // Initialize on first use, so ordinary chat works even if the standalone server is offline.
        return McpClient.sync(transport).initializationTimeout(Duration.ofSeconds(5))
                .requestTimeout(Duration.ofSeconds(18)).build();
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(name = "spring.ai.google.genai.api-key")
    @ConditionalOnProperty(name = "spring.ai.google.genai.vertex-ai", havingValue = "false", matchIfMissing = true)
    static Client googleGenAiClient(GoogleGenAiConnectionProperties connection) {
        return Client.builder().apiKey(connection.getApiKey()).httpOptions(geminiHttpOptions()).build();
    }

    static HttpOptions geminiHttpOptions() {
        // Give transient server failures one retry. Never retry a quota or authentication error.
        var retry = HttpRetryOptions.builder().attempts(2).initialDelay(0.25).maxDelay(0.5)
                .httpStatusCodes(500, 502, 503, 504).build();
        return HttpOptions.builder().timeout(90_000).retryOptions(retry).build();
    }
}
