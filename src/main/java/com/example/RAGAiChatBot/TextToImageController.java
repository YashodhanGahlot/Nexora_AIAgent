package com.example.RAGAiChatBot;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public record TextToImageController(TextToImageService service) {

    @PostMapping(value = "/api/text-to-image", consumes = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<byte[]> generate(@RequestBody String prompt,
                                           @RequestParam(defaultValue = "auto") String style) {
        var image = service.generate(prompt, style);
        return ResponseEntity.ok().contentType(image.type()).cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff").body(image.bytes());
    }
}
