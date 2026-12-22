package com.example.RAGAiChatBot;

import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import org.springframework.ai.model.google.genai.autoconfigure.chat.GoogleGenAiConnectionProperties;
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

    @Bean(destroyMethod = "close")
    McpSyncClient mcpClient(BundledMcpServer server) {
        String url = server.start();
        var transport = HttpClientStreamableHttpTransport.builder(url).endpoint("/mcp").build();
        var client = McpClient.sync(transport).initializationTimeout(Duration.ofSeconds(5))
                .requestTimeout(Duration.ofSeconds(18)).build();
        try {
            var result = client.initialize();
            if (!"nexora".equals(result.serverInfo().name()) || result.capabilities().tools() == null) {
                throw new IllegalStateException("Expected the Nexora MCP tool server.");
            }
            return client;
        } catch (RuntimeException failure) {
            client.close();
            throw new IllegalStateException("Bundled MCP server handshake failed at " + url + "/mcp", failure);
        }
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
