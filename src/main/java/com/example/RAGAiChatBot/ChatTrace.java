package com.example.RAGAiChatBot;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;
import reactor.core.publisher.SignalType;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** One subscription's console metrics. No prompts, tool payloads or model text are retained. */
final class ChatTrace {

    static final String KEY = ChatTrace.class.getName();
    private static final Logger log = LoggerFactory.getLogger(ChatTrace.class);

    private final String id = UUID.randomUUID().toString();
    private final long started = System.nanoTime();
    private String outcome = "fallback";
    private int modelCalls;
    private int reportedCalls;
    private int toolCalls;
    private long inputTokens;
    private long outputTokens;
    private long totalTokens;

    static ChatTrace from(ChatClientRequest request) {
        return (ChatTrace) request.context().computeIfAbsent(KEY, key -> new ChatTrace());
    }

    void start() {
        log.info("request={} event=start", id);
    }

    void retrieval(HybridPolicyRetriever.Retrieval result, long start) {
        log.info("request={} event=retrieval type=hybrid semanticHits={} keywordHits={} uniqueHits={} sections={} durationMs={}",
                id, result.semanticHits(), result.keywordHits(), result.uniqueHits(), result.sections().size(), elapsed(start));
    }

    void route(String selected) {
        log.info("request={} event=route tool={}", id, selected);
    }

    synchronized void outcome(String status) {
        outcome = status;
    }

    void review(int attempt, String decision) {
        log.info("request={} event=review attempt={} decision={}", id, attempt, decision);
    }

    void failure(Throwable error) {
        if (error instanceof java.util.concurrent.TimeoutException) {
            outcome("timeout");
        }
        log.warn("request={} event=failure type={}", id, error.getClass().getSimpleName());
    }

    synchronized ModelCall beginModel(String stage) {
        modelCalls++;
        return new ModelCall(this, stage, System.nanoTime());
    }

    record ModelCall(ChatTrace trace, String stage, long start) {
        void finish(ChatResponse response) {
            trace.recordModel(stage, start, response);
        }
    }

    private synchronized void recordModel(String stage, long start, ChatResponse response) {
        var metadata = response == null ? null : response.getMetadata();
        var usage = metadata == null ? null : metadata.getUsage();
        String model = metadata == null ? null : metadata.getModel();
        if (model == null || !model.matches("gemini-[a-zA-Z0-9._-]{1,80}")) {
            model = "unreported";
        }
        if (usage == null || usage.getPromptTokens() == null || usage.getCompletionTokens() == null
                || usage.getTotalTokens() == null || usage.getTotalTokens() <= 0) {
            log.info("request={} event=model stage={} model={} usage=unavailable durationMs={}",
                    id, stage, model, elapsed(start));
            return;
        }
        reportedCalls++;
        inputTokens += usage.getPromptTokens();
        outputTokens += usage.getCompletionTokens();
        // Provider totals can include extra tokens, e.g. reasoning.
        totalTokens += usage.getTotalTokens();
        log.info("request={} event=model stage={} model={} inputTokens={} outputTokens={} totalTokens={} durationMs={}",
                id, stage, model, usage.getPromptTokens(), usage.getCompletionTokens(), usage.getTotalTokens(), elapsed(start));
    }

    String call(String stage, ChatClient.ChatClientRequestSpec prompt) {
        var call = beginModel(stage);
        var response = prompt.call().chatResponse();
        call.finish(response);
        return response == null || response.getResult() == null ? null : response.getResult().getOutput().getText();
    }

    ToolCallback observeTool(String selected, ToolCallback delegate) {
        return new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return delegate.getToolDefinition();
            }

            @Override
            public ToolMetadata getToolMetadata() {
                return delegate.getToolMetadata();
            }

            @Override
            public String call(String input) {
                return executeTool(selected, () -> delegate.call(input));
            }

            @Override
            public String call(String input, ToolContext context) {
                return executeTool(selected, () -> delegate.call(input, context));
            }
        };
    }

    private String executeTool(String selected, Supplier<String> invocation) {
        long start = System.nanoTime();
        synchronized (this) {
            toolCalls++;
        }
        boolean success = false;
        try {
            String result = invocation.get();
            success = true;
            return result;
        } finally {
            log.info("request={} event=tool tool={} status={} durationMs={}",
                    id, selected, success ? "success" : "error", elapsed(start));
        }
    }

    synchronized void finish(SignalType signal) {
        String status = switch (signal) {
            case CANCEL -> "cancelled";
            case ON_ERROR -> "error";
            default -> outcome;
        };
        boolean unavailable = modelCalls > 0 && reportedCalls == 0;
        log.info("request={} event=end status={} modelCalls={} toolCalls={} inputTokens={} outputTokens={} totalTokens={} missingUsage={} durationMs={}",
                id, status, modelCalls, toolCalls, unavailable ? "n/a" : inputTokens, unavailable ? "n/a" : outputTokens,
                unavailable ? "n/a" : totalTokens, modelCalls - reportedCalls, elapsed(started));
    }

    private static long elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}
