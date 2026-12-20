package com.example.RAGAiChatBot;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;

@Service
public record VoiceToTextService(MediaGuardrails guardrails, MediaToolsClient tools, GeminiMedia gemini) {

    public String transcribe(MultipartFile file) {
        if (file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The recording is empty.");
        }
        byte[] audio;
        try {
            audio = file.getBytes();
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not read the recording.");
        }
        String type = tools.audioType(audio);
        String text = gemini.transcribe(audio, type);
        guardrails.checkTranscript(text);
        return text;
    }
}
