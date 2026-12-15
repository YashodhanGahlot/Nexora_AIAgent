package com.example.RAGAiChatBot;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;

import java.util.ArrayList;
import java.util.List;

record PolicyEvidence(String retrievedSections, List<AssistantMessage.ToolCall> calls,
                      List<ToolResponseMessage.ToolResponse> results) {

    static final String KEY = PolicyEvidence.class.getName();

    static PolicyEvidence from(ChatClientRequest request) {
        var calls = new ArrayList<AssistantMessage.ToolCall>();
        var results = new ArrayList<ToolResponseMessage.ToolResponse>();
        for (var message : request.prompt().getInstructions()) {
            if (message instanceof AssistantMessage assistant) {
                calls.addAll(assistant.getToolCalls());
            } else if (message instanceof ToolResponseMessage tools) {
                results.addAll(tools.getResponses());
            }
        }
        String excerpts = (String) request.context().get(HybridRetrievalAdvisor.EXCERPTS);
        return new PolicyEvidence(excerpts, List.copyOf(calls), List.copyOf(results));
    }
}
