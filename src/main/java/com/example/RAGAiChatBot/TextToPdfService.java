package com.example.RAGAiChatBot;

import org.springframework.stereotype.Service;

@Service
public record TextToPdfService(MediaGuardrails guardrails, MediaToolsClient tools) {

    public byte[] render(String text) {
        guardrails.checkInput(text);
        return tools.renderPdf(text);
    }
}
