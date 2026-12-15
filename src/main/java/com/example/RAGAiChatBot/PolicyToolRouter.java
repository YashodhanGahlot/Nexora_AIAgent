package com.example.RAGAiChatBot;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions.ToolChoice;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

@Component
final class PolicyToolRouter extends ToolCallingAdvisor {

    private static final String REQUIRED = PolicyToolRouter.class.getName() + ".required";
    private static final String MODEL_CALL = PolicyToolRouter.class.getName() + ".modelCall";
    private static final Pattern POLICY_ID = Pattern.compile("\\b(?:ret|shp|can|war)-\\d{3}\\b");
    private static final Pattern CATALOG = Pattern.compile(
            "\\b(?:list|show|display|give|what are)(?: me)?(?: a list of)?(?: all)?(?: the| your| nexora)?(?: available)? policies\\b"
            + "|\\b(?:what|which) (?:nexora )?policies (?:are available|do you (?:have|offer)|does nexora (?:have|offer))\\b"
            + "|\\b(?:all policies|available policies|policy (?:ids|names|list|catalog|catalogue))\\b");

    private final Optional<SyncMcpToolCallbackProvider> provider;
    private final boolean enabled;

    PolicyToolRouter(Optional<SyncMcpToolCallbackProvider> provider,
                     @Value("${spring.ai.mcp.client.enabled:true}") boolean enabled) {
        super(ToolCallingManager.builder().resolutionFallbackEnabled(false).maxTotalToolCalls(1).build(),
                DEFAULT_TOOL_EXECUTION_ELIGIBILITY_CHECKER, DEFAULT_ORDER, true);
        this.provider = provider;
        this.enabled = enabled;
    }

    static String selectTool(String question) {
        String normalized = Normalizer.normalize(question, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
        long references = POLICY_ID.matcher(normalized).results()
                .map(match -> match.group()).distinct().limit(2).count();
        if (references == 1) {
            return "read_policy";
        }
        if (references == 0 && CATALOG.matcher(normalized).find()) {
            return "list_policies";
        }
        return "search_policies";
    }

    private ChatClientRequest route(ChatClientRequest request) {
        var trace = ChatTrace.from(request);
        var prompt = request.prompt();
        var options = ((GoogleGenAiChatOptions) prompt.getOptions()).mutate().googleSearchRetrieval(false);
        if (!enabled || prompt.getInstructions().getLast() instanceof ToolResponseMessage) {
            // No callbacks are executable while composing the answer.
            var answerOptions = options.toolCallbacks(List.of()).toolChoice(null).build();
            return request.mutate()
                    .context(PolicyEvidence.KEY, PolicyEvidence.from(request))
                    .context(MODEL_CALL, trace.beginModel("answer"))
                    .prompt(prompt.mutate().chatOptions(answerOptions).build()).build();
        }

        // Only use the original question. Retrieved sections contain unrelated policy IDs.
        String question = (String) request.context().getOrDefault(HybridRetrievalAdvisor.QUESTION,
                prompt.getUserMessage().getText());
        String name = selectTool(question);
        trace.route(name);
        ToolCallback selected = Arrays.stream(provider.orElseThrow().getToolCallbacks())
                .filter(tool -> name.equals(tool.getToolDefinition().name()))
                .findFirst().orElseThrow(() -> new IllegalStateException("Selected policy tool unavailable"));
        var toolOptions = options.toolCallbacks(List.of(trace.observeTool(name, selected)))
                .toolChoice(new ToolChoice(ToolChoice.Mode.ANY, List.of(name))).build();
        return request.mutate().context(REQUIRED, name)
                .context(MODEL_CALL, trace.beginModel("tool_request"))
                .prompt(prompt.mutate().chatOptions(toolOptions).build()).build();
    }

    private ChatClientResponse validate(ChatClientResponse response) {
        // One aggregated response per model round, before Spring accumulates prior rounds.
        if (response.context().get(MODEL_CALL) instanceof ChatTrace.ModelCall call) {
            call.finish(response.chatResponse());
        }
        String required = (String) response.context().get(REQUIRED);
        var calls = response.chatResponse().getResults().stream()
                .flatMap(result -> result.getOutput().getToolCalls().stream()).toList();
        // Check the complete response before Spring executes any call in the batch.
        boolean valid = required == null ? calls.isEmpty()
                : calls.size() == 1 && required.equals(calls.getFirst().name());
        if (!valid) {
            throw new IllegalStateException("Model did not follow the policy tool selection");
        }
        return response;
    }

    @Override
    protected ChatClientRequest doBeforeStream(ChatClientRequest request, StreamAdvisorChain chain) {
        return route(request);
    }

    @Override
    protected ChatClientResponse doAfterStream(ChatClientResponse response, StreamAdvisorChain chain) {
        return validate(response);
    }

    @Override
    protected ChatClientRequest doBeforeCall(ChatClientRequest request, CallAdvisorChain chain) {
        return route(request);
    }

    @Override
    protected ChatClientResponse doAfterCall(ChatClientResponse response, CallAdvisorChain chain) {
        return validate(response);
    }
}
