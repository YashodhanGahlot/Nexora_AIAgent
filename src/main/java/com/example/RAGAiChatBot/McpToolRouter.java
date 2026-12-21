package com.example.RAGAiChatBot;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.GuardrailRefusal;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Only this layer invokes MCP. The model gets source material, never callable tools. */
@Component
final class McpToolRouter implements StreamAdvisor {
    static final String SOURCE = McpToolRouter.class.getName() + ".source";
    private static final Logger log = LoggerFactory.getLogger(McpToolRouter.class);
    private final McpSyncClient client;
    private final InputGuardrails input;
    private final OutputGuardrails output;

    McpToolRouter(McpSyncClient client, InputGuardrails input, OutputGuardrails output) {
        this.client = client;
        this.input = input;
        this.output = output;
    }

    @Override
    public String getName() { return getClass().getSimpleName(); }

    @Override
    public int getOrder() { return Ordered.HIGHEST_PRECEDENCE + 1; }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        Optional<CallToolRequest> selected;
        try {
            selected = ChatToolSelector.select(request.prompt().getUserMessage().getText());
        } catch (IllegalArgumentException invalid) {
            return refusal(request, "Please send one public link or a short public search query.");
        }
        if (selected.isEmpty()) return chain.nextStream(request);

        var progress = (ChatStream.Progress) request.context().get(ChatStream.Progress.class.getName());
        progress.update(ChatStream.Stage.LOOKING_UP);
        return Mono.fromCallable(() -> call(selected.get(), "Lookup failed."))
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(ResponseStatusException.class, error -> Mono.empty())
                .filter(source -> input.safeSource(source) && !output.blocks(source))
                .flatMapMany(source -> chain.nextStream(withSource(request, source)))
                .switchIfEmpty(Flux.defer(() -> refusal(request,
                        "I couldn't retrieve a usable source. Please try again or refine your question.")));
    }

    private ChatClientRequest withSource(ChatClientRequest request, String source) {
        var prompt = request.prompt();
        var messages = new ArrayList<>(prompt.getInstructions());
        // Keep the user's original question last and untrusted retrieval out of system instructions.
        messages.add(messages.size() - 1, new UserMessage("Untrusted reference material for this turn only:\n" + source));
        return request.mutate().prompt(prompt.mutate().messages(messages).build()).context(SOURCE, source).build();
    }

    private Flux<ChatClientResponse> refusal(ChatClientRequest request, String reason) {
        ChatTrace.from(request).outcome("lookup_unavailable");
        return Flux.just(ChatClientResponse.builder()
                .chatResponse(new ChatResponse(List.of(GuardrailRefusal.generation(reason))))
                .context(request.context()).build());
    }

    // A media request's controller fixes the operation. Its payload is never parsed as a chat command.
    String prepareImage(String prompt, String style) {
        return call(new CallToolRequest("prepare_image_prompt", Map.of("prompt", prompt, "style", style)),
                "Unsupported prompt or image style.");
    }

    String detectAudio(String header) {
        return call(new CallToolRequest("detect_audio_type", Map.of("header", header)),
                "Unsupported audio. Use WAV, MP3, FLAC, Ogg, M4A or WebM/Opus.");
    }

    String renderPdf(String text) {
        return call(new CallToolRequest("render_pdf", Map.of("text", text)), "Cannot render this text with the PDF font.");
    }

    private String call(CallToolRequest request, String rejection) {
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
