package com.example.RAGAiChatBot;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
class ConversationMemory {

    record Listing(UUID id, String title, Instant createdAt, Instant updatedAt) {}
    record Context(String summary, List<Exchange> exchanges) {}
    record Exchange(String sentAt, String user, String answeredAt, String assistant) {}

    private final ConversationRepository conversations;
    private final ConversationSummaryRepository summaries;

    ConversationMemory(ConversationRepository conversations, ConversationSummaryRepository summaries) {
        this.conversations = conversations;
        this.summaries = summaries;
    }

    ConversationSummary thread(String owner, UUID id) {
        return summaries.findByIdAndOwnerHash(id, owner)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    List<Listing> list(String owner) {
        return summaries.findTop50ByOwnerHashOrderByUpdatedAtDesc(owner).stream()
                .map(s -> new Listing(s.getId(), s.getTitle(), s.getCreatedAt(), s.getUpdatedAt())).toList();
    }

    List<Conversation> history(String owner, UUID id, int before) {
        var thread = thread(owner, id);
        int last = Math.min(thread.getTurnCount(), before - 1);
        return conversations.findByThreadAndTurnNumberBetweenOrderByTurnNumber(thread, last - 24, last);
    }

    Context recent(ConversationSummary thread) {
        int last = thread.getTurnCount();
        if (last == 0) return new Context("", List.of());
        // Include the last exchange even if it was just summarized. Bound retries after a failed summary.
        int first = Math.max(last - 3, Math.min(last, thread.getSummarizedThrough() + 1));
        return context(thread, first, last);
    }

    Context context(ConversationSummary thread, int first, int last) {
        var exchanges = conversations.findByThreadAndTurnNumberBetweenOrderByTurnNumber(thread, first, last)
                .stream().map(c -> new Exchange(c.getSentAt().toString(), c.getUserMessage(),
                        c.getAnsweredAt().toString(), excerpt(c.getAssistantMessage()))).toList();
        return new Context(thread.getSummary(), exchanges);
    }

    private String excerpt(String answer) {
        if (answer.codePointCount(0, answer.length()) <= 2500) return answer;
        return answer.substring(0, answer.offsetByCodePoints(0, 2500)) + "…";
    }

    @Transactional
    public ConversationSummary append(ConversationSummary thread, String question, Instant sent, String answer) {
        // Flush the version check before inserting the next exchange. Model calls run outside this transaction.
        thread.advance(Instant.now());
        var saved = summaries.saveAndFlush(thread);
        conversations.save(new Conversation(saved, question, sent, answer));
        return saved;
    }
}
