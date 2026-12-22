package com.example.RAGAiChatBot;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class McpToolClientTests {
    private final McpSyncClient mcp = mock(McpSyncClient.class);
    private final McpToolClient client = new McpToolClient(mcp);
    private final CallToolRequest request = new CallToolRequest("render_pdf", Map.of("text", "Hello"));

    @Test
    void rejectsBlankText() {
        when(mcp.callTool(request)).thenReturn(CallToolResult.builder().addTextContent(" ").build());
        assertFailure(HttpStatus.BAD_GATEWAY, "Invalid tool response.");
    }

    @Test
    void rejectsMultipleResults() {
        when(mcp.callTool(request)).thenReturn(
                CallToolResult.builder().addTextContent("first").addTextContent("second").build());
        assertFailure(HttpStatus.BAD_GATEWAY, "Invalid tool response.");
    }

    @Test
    void usesTheCallersRejectionMessageInsteadOfRemoteDiagnostics() {
        when(mcp.callTool(request)).thenReturn(
                CallToolResult.builder().isError(true).addTextContent("private diagnostics").build());
        assertFailure(HttpStatus.UNPROCESSABLE_CONTENT, "Cannot render.");
    }

    @Test
    void hidesConnectionFailureDetails() {
        when(mcp.callTool(request)).thenThrow(new IllegalStateException("private diagnostics"));
        assertFailure(HttpStatus.SERVICE_UNAVAILABLE, "Tools are unavailable. Please retry.");
    }

    private void assertFailure(HttpStatus status, String reason) {
        var error = assertThrows(ResponseStatusException.class, () -> client.call(request, "Cannot render."));
        assertThat(error.getStatusCode()).isEqualTo(status);
        assertThat(error.getReason()).isEqualTo(reason);
    }
}
