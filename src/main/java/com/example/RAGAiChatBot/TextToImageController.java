package com.example.RAGAiChatBot;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public record TextToImageController(TextToImageService service, MediaHistory history) {

    @PostMapping(value = "/api/text-to-image", consumes = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<byte[]> generate(@RequestBody String prompt,
            @RequestParam(defaultValue = "auto") String style,
            @RequestHeader(value = ConversationSession.HEADER, required = false) UUID id) {
        return history.generate(id, prompt, sent -> Conversation.image(prompt, sent, style, service.generate(prompt, style)));
    }
}
