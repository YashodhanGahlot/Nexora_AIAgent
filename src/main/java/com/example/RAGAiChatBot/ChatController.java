package com.example.RAGAiChatBot;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.WebUtils;
import reactor.core.publisher.Flux;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@RestController
public class ChatController {

    private static final String CONVERSATION_ID = "X-Conversation-Id";
    private static final String OWNER_COOKIE = "nexora_owner";
    private final ChatService chatService;
    private final ConversationMemory memory;

    public ChatController(ChatService chatService, ConversationMemory memory) {
        this.chatService = chatService;
        this.memory = memory;
    }

    @PostMapping(value = "/api/chat", consumes = MediaType.TEXT_PLAIN_VALUE)
    public Flux<String> chat(@RequestBody String query, @RequestHeader(value = CONVERSATION_ID, required = false) UUID id,
                             HttpServletRequest request, HttpServletResponse response) {
        return chatService.ask(query, owner(request, response), id).map(reply -> {
            if (reply.conversationId() != null) response.setHeader(CONVERSATION_ID, reply.conversationId().toString());
            return reply.text();
        }).flux();
    }

    @PostMapping(value = "/api/chat", consumes = MediaType.TEXT_PLAIN_VALUE, produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ChatStream.Event> stream(@RequestBody String query,
            @RequestHeader(value = CONVERSATION_ID, required = false) UUID id,
            HttpServletRequest request, HttpServletResponse response) {
        String owner = owner(request, response);
        response.setHeader("X-Accel-Buffering", "no");
        return ChatStream.events(progress -> chatService.ask(query, owner, id, progress));
    }

    @GetMapping("/api/conversations")
    public List<ConversationMemory.Listing> conversations(HttpServletRequest request, HttpServletResponse response) {
        return memory.list(owner(request, response));
    }

    @GetMapping("/api/conversations/{id}")
    public List<Conversation> history(@PathVariable UUID id,
                                      @RequestParam(defaultValue = "2147483647") int beforeTurn,
                                      HttpServletRequest request, HttpServletResponse response) {
        return memory.history(owner(request, response), id, Math.max(1, beforeTurn));
    }

    private String owner(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        var cookie = WebUtils.getCookie(request, OWNER_COOKIE);
        String token = cookie == null ? "" : cookie.getValue();
        if (!token.matches("[a-f0-9-]{36}")) {
            token = UUID.randomUUID().toString();
            var owner = ResponseCookie.from(OWNER_COOKIE, token).httpOnly(true).secure(request.isSecure())
                    .sameSite("Strict").path("/api").maxAge(Duration.ofDays(30)).build();
            response.addHeader(HttpHeaders.SET_COOKIE, owner.toString());
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
