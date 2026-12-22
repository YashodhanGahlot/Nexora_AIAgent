package com.example.RAGAiChatBot;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;

@Component
record McpToolClient(McpSyncClient client) {
    private static final Logger log = LoggerFactory.getLogger(McpToolClient.class);

    String call(CallToolRequest request, String rejection) {
        long start = System.nanoTime();
        CallToolResult result;
        try {
            result = client.callTool(request);
        } catch (RuntimeException error) {
            log.warn("event=tool tool={} status=unavailable type={}", request.name(), error.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Tools are unavailable. Please retry.");
        }
        boolean failed = result == null || Boolean.TRUE.equals(result.isError());
        log.info("event=tool tool={} status={} durationMs={}", request.name(), failed ? "rejected" : "ok",
                Duration.ofNanos(System.nanoTime() - start).toMillis());
        if (failed) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, rejection);
        if (result.content() == null || result.content().size() != 1
                || !(result.content().getFirst() instanceof TextContent value)
                || value.text() == null || value.text().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Invalid tool response.");
        }
        return value.text();
    }
}
