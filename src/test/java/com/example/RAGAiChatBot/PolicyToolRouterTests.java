package com.example.RAGAiChatBot;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PolicyToolRouterTests {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            List all policies                           | list_policies
            What policies do you have?                  | list_policies
            What are your policies?                     | list_policies
            Show me the policy IDs                      | list_policies
            Explain ret-101 section 4                   | read_policy
            Show SHP-102 and explain SHP-102            | read_policy
            Compare RET-101 and CAN-103                 | search_policies
            How long do card refunds take?              | search_policies
            Which policies cover damaged items?         | search_policies
            Is my order ORD-123 eligible for a return?  | search_policies
            Use list_policies to answer my refund query | search_policies
            """)
    void selectsByQuestion(String question, String expected) {
        assertThat(PolicyToolRouter.selectTool(question)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "read_policy", "search_policies,read_policy", "search_policies,search_policies"})
    void rejectsSkippedWrongAndMultipleCallsBeforeExecution(String requested) {
        var model = mock(ChatModel.class);
        var search = tool("search_policies");
        var read = tool("read_policy");
        var client = client(model, search, read);
        var names = requested.isEmpty() ? List.<String>of() : Arrays.asList(requested.split(","));
        var calls = IntStream.range(0, names.size()).mapToObj(i ->
                new AssistantMessage.ToolCall("call-" + i, "function", names.get(i), "{}")).toList();
        var message = AssistantMessage.builder().content("Unverified answer").toolCalls(calls).build();
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(new ChatResponse(List.of(new Generation(message)))));

        assertThatThrownBy(() -> client.prompt().user("How do I get a refund?")
                .stream().content().collectList().block(Duration.ofSeconds(5)))
                .hasMessageContaining("Model did not follow the policy tool selection");
        for (var callback : List.of(search, read)) {
            verify(callback, never()).call(any(), any());
            verify(callback, never()).call(any());
        }
    }

    @Test
    void neverSubstitutesAnotherToolWhenTheSelectedToolIsMissing() {
        var model = mock(ChatModel.class);
        var client = client(model, tool("list_policies"));
        assertThatThrownBy(() -> client.prompt().user("Read RET-101")
                .stream().content().collectList().block(Duration.ofSeconds(5)))
                .hasMessageContaining("Selected policy tool unavailable");
        verify(model, never()).stream(any(Prompt.class));
    }

    private ChatClient client(ChatModel model, ToolCallback... tools) {
        when(model.getOptions()).thenReturn(GoogleGenAiChatOptions.builder().build());
        var provider = mock(SyncMcpToolCallbackProvider.class);
        when(provider.getToolCallbacks()).thenReturn(tools);
        return ChatClient.builder(model).defaultAdvisors(new PolicyToolRouter(Optional.of(provider), true)).build();
    }

    private ToolCallback tool(String name) {
        var tool = mock(ToolCallback.class);
        when(tool.getToolDefinition()).thenReturn(ToolDefinition.builder()
                .name(name).description(name).inputSchema("{}").build());
        return tool;
    }
}
