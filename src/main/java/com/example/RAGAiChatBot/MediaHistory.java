package com.example.RAGAiChatBot;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.SignalType;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Function;

@Service
record MediaHistory(ConversationSession session, ConversationMemory memory, ConversationSummarizer summarizer) {

    ResponseEntity<byte[]> generate(UUID id, String question, Function<Instant, Conversation> generate) {
        Instant sent = Instant.now();
        String owner = session.owner();
        // Check ownership before invoking any tool. Keep generation outside the write transaction.
        var thread = id == null ? new ConversationSummary(owner, question, sent) : memory.thread(owner, id);
        var trace = new ChatTrace();
        trace.start();
        trace.outcome("media_failed");
        try {
            var turn = generate.apply(sent);
            var saved = memory.append(thread, turn);
            summarizer.refresh(saved, trace);
            trace.outcome("media_saved");
            var file = turn.file();
            return response(saved.getId(), file, MediaType.APPLICATION_PDF.equals(file.type()));
        } catch (OptimisticLockingFailureException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This chat changed. Refresh and try again.");
        } finally {
            trace.finish(SignalType.ON_COMPLETE);
        }
    }

    static ResponseEntity<byte[]> response(UUID id, ConversationFile file, boolean download) {
        MediaType type = file.type();
        boolean pdf = MediaType.APPLICATION_PDF.equals(type);
        String extension = pdf ? "pdf" : MediaType.IMAGE_JPEG.equals(type) ? "jpg" : "png";
        var disposition = download ? ContentDisposition.attachment() : ContentDisposition.inline();
        return ResponseEntity.ok().contentType(type).cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header(ConversationSession.HEADER, id.toString())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.filename("nexora." + extension).build().toString())
                .body(file.bytes());
    }
}
