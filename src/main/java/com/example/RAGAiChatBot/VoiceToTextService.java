package com.example.RAGAiChatBot;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Arrays;

@Service
public record VoiceToTextService(MediaGuardrails guardrails, MediaToolsClient tools, GeminiMedia gemini) {

    public String transcribe(MultipartFile file) {
        if (file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The recording is empty.");
        }
        byte[] audio;
        String type;
        try (var stream = file.getInputStream()) {
            // Reject unsupported formats before allocating or copying the entire upload.
            var header = stream.readNBytes(MediaToolsClient.AUDIO_HEADER_BYTES);
            type = tools.audioType(header);
            int size = Math.toIntExact(file.getSize());
            audio = header.length == size ? header : Arrays.copyOf(header, size);
            int remaining = size - header.length;
            if (remaining < 0 || stream.readNBytes(audio, header.length, remaining) != remaining || stream.read() != -1) {
                throw new IOException("Unexpected recording size");
            }
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not read the recording.");
        }
        String text = gemini.transcribe(audio, type);
        guardrails.checkTranscript(text);
        return text;
    }
}
