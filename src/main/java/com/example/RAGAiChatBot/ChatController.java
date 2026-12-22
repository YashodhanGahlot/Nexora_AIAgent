package com.example.RAGAiChatBot;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.UUID;

@RestController
public class ChatController {

    private final ConversationSession session;
    private final ChatService chatService;
    private final ConversationMemory memory;

    public ChatController(ChatService chatService, ConversationMemory memory, ConversationSession session) {
        this.session = session;
        this.chatService = chatService;
        this.memory = memory;
    }

    @PostMapping(value = "/api/chat", consumes = MediaType.TEXT_PLAIN_VALUE)
    public Flux<String> chat(@RequestBody String query,
                             @RequestHeader(value = ConversationSession.HEADER, required = false) UUID id,
                             @RequestHeader(value = "X-Transcribed", defaultValue = "false") boolean transcribed,
                             HttpServletResponse response) {
        return chatService.ask(query, session.owner(), id, transcribed, stage -> {}).map(reply -> {
            if (reply.conversationId() != null) response.setHeader(ConversationSession.HEADER, reply.conversationId().toString());
            return reply.text();
        }).flux();
    }

    @PostMapping(value = "/api/chat", consumes = MediaType.TEXT_PLAIN_VALUE, produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ChatStream.Event> stream(@RequestBody String query,
            @RequestHeader(value = ConversationSession.HEADER, required = false) UUID id,
            @RequestHeader(value = "X-Transcribed", defaultValue = "false") boolean transcribed,
            HttpServletResponse response) {
        String owner = session.owner();
        response.setHeader("X-Accel-Buffering", "no");
        return ChatStream.events(progress -> chatService.ask(query, owner, id, transcribed, progress));
    }

    @GetMapping("/api/conversations")
    public List<ConversationMemory.Listing> conversations() {
        return memory.list(session.owner());
    }

    @DeleteMapping("/api/conversations")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clearHistory() {
        memory.clearHistory(session.owner());
    }

    @GetMapping("/api/conversations/{id}")
    public List<Conversation> history(@PathVariable UUID id,
                                      @RequestParam(defaultValue = "2147483647") int beforeTurn) {
        return memory.history(session.owner(), id, Math.max(1, beforeTurn));
    }

    @GetMapping("/api/conversations/{id}/turns/{turnId}/file")
    public ResponseEntity<byte[]> file(@PathVariable UUID id, @PathVariable UUID turnId,
                                       @RequestParam(defaultValue = "false") boolean download) {
        return MediaHistory.response(id, memory.file(session.owner(), id, turnId), download);
    }
}
