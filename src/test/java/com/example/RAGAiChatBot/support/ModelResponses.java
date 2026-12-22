package com.example.RAGAiChatBot.support;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import java.util.List;

public final class ModelResponses {
    public static final String APPROVE = "{\"approved\":true,\"feedback\":\"\"}";

    private ModelResponses() {}

    public static ChatResponse reply(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }
}
