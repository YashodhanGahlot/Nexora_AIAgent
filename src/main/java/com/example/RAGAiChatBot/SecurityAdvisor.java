package com.example.RAGAiChatBot;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.GuardrailRefusal;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Optional;

@Component
public final class SecurityAdvisor implements CallAdvisor, StreamAdvisor {

    private final InputGuardrails guardrails;

    public SecurityAdvisor(InputGuardrails guardrails) {
        this.guardrails = guardrails;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }

    @Override
    public String getName() {
        return getClass().getSimpleName();
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        return refusal(request).orElseGet(() -> chain.nextCall(request));
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        return refusal(request).map(Flux::just).orElseGet(() -> chain.nextStream(request));
    }

    private Optional<ChatClientResponse> refusal(ChatClientRequest request) {
        String question = request.prompt().getUserMessage().getText();
        return guardrails.rejectionFor(question).map(reason -> {
            ChatTrace.from(request).outcome("input_blocked");
            return ChatClientResponse.builder()
                    .chatResponse(new ChatResponse(List.of(GuardrailRefusal.generation(reason))))
                    .context(request.context())
                    .build();
        });
    }
}
