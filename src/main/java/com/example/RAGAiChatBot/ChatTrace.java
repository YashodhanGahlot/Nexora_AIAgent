package com.example.RAGAiChatBot;

import com.google.genai.errors.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.core.NestedExceptionUtils;
import reactor.core.publisher.SignalType;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** One subscription's console metrics. No prompts or model text are retained. */
final class ChatTrace {

    static final String KEY = ChatTrace.class.getName();
    private static final Logger log = LoggerFactory.getLogger(ChatTrace.class);

    private final String id = UUID.randomUUID().toString();
    private final long started = System.nanoTime();
    private String outcome = "fallback";
    private int modelCalls;
    private int reportedCalls;
    private long inputTokens;
    private long outputTokens;
    private long totalTokens;

    static ChatTrace from(ChatClientRequest request) {
        return (ChatTrace) request.context().computeIfAbsent(KEY, key -> new ChatTrace());
    }

    void start() {
        log.info("request={} event=start", id);
    }

    ChatTrace summaryTask() {
        var task = new ChatTrace();
        log.info("request={} event=summary_start parent={}", task.id, id);
        task.outcome("summary_skipped");
        return task;
    }

    synchronized void outcome(String status) {
        outcome = status;
    }

    void review(int attempt, String decision) {
        log.info("request={} event=review attempt={} decision={}", id, attempt, decision);
    }

    void summaryFailure(Throwable error) {
        log.warn("request={} event=summary_skipped type={}", id, error.getClass().getSimpleName());
    }

    void failure(Throwable error) {
        if (error instanceof java.util.concurrent.TimeoutException) {
            outcome("timeout");
        }
        Throwable cause = NestedExceptionUtils.getMostSpecificCause(error);
        if (cause instanceof ApiException api) {
            log.warn("request={} event=failure type={} httpStatus={}", id, api.getClass().getSimpleName(), api.code());
        } else {
            log.warn("request={} event=failure type={}", id, cause.getClass().getSimpleName());
        }
    }

    synchronized ModelCall beginModel(String stage) {
        modelCalls++;
        return new ModelCall(this, stage, System.nanoTime());
    }

    record ModelCall(ChatTrace trace, String stage, long start) {
        String finish(ChatResponse response) {
            trace.recordModel(stage, start, response);
            if (response == null || response.getResult() == null || response.hasToolCalls()) {
                return null;
            }
            return response.getResult().getOutput().getText();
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
        return call.finish(prompt.call().chatResponse());
    }

    synchronized void finish(SignalType signal) {
        String status = switch (signal) {
            case CANCEL -> "cancelled";
            case ON_ERROR -> "error";
            default -> outcome;
        };
        boolean unavailable = modelCalls > 0 && reportedCalls == 0;
        log.info("request={} event=end status={} modelCalls={} inputTokens={} outputTokens={} totalTokens={} missingUsage={} durationMs={}",
                id, status, modelCalls, unavailable ? "n/a" : inputTokens, unavailable ? "n/a" : outputTokens,
                unavailable ? "n/a" : totalTokens, modelCalls - reportedCalls, elapsed(started));
    }

    private static long elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}
