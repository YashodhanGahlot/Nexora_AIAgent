package com.example.RAGAiChatBot;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public record TextToPdfController(TextToPdfService service, MediaHistory history) {

    @PostMapping(value = "/api/text-to-pdf", consumes = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<byte[]> render(@RequestBody String text,
            @RequestHeader(value = ConversationSession.HEADER, required = false) UUID id) {
        return history.generate(id, text, sent -> Conversation.pdf(text, sent, service.render(text)));
    }
}
