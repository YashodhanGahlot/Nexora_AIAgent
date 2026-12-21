package com.example.RAGAiChatBot;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.web.context.annotation.RequestScope;
import org.springframework.web.util.WebUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;

/** The same browser owns its text and media turns. Only the cookie hash reaches storage. */
@Component
@RequestScope
class ConversationSession {
    static final String HEADER = "X-Conversation-Id";
    private static final String OWNER_COOKIE = "nexora_owner";
    private final String owner;

    ConversationSession(HttpServletRequest request, HttpServletResponse response) {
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
            this.owner = HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    String owner() {
        return owner;
    }
}
