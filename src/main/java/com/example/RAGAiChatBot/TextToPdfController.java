package com.example.RAGAiChatBot;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public record TextToPdfController(TextToPdfService service) {

    @PostMapping(value = "/api/text-to-pdf", consumes = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<byte[]> render(@RequestBody String text) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"nexora.pdf\"")
                .header("X-Content-Type-Options", "nosniff").body(service.render(text));
    }
}
