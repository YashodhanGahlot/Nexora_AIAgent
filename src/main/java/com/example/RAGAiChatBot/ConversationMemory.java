package com.example.RAGAiChatBot;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
class ConversationMemory {

    record Listing(UUID id, String title, Instant createdAt, Instant updatedAt) {}
    record Snapshot(ConversationSummary thread, Context history) {}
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

    ConversationFile file(String owner, UUID id, UUID turnId) {
        return conversations.findByIdAndThreadIdAndThreadOwnerHash(turnId, id, owner)
                .map(Conversation::file)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    List<Listing> list(String owner) {
        return summaries.findTop50ByOwnerHashOrderByUpdatedAtDesc(owner);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void clearHistory(String owner) {
        // Use the same snapshot for files and turns without loading image or PDF bytes.
        var files = conversations.attachmentIds(owner);
        conversations.deleteTurns(owner);
        if (!files.isEmpty()) conversations.deleteAttachments(files);
        summaries.deleteThreads(owner);
    }

    List<Conversation> history(String owner, UUID id, int before) {
        var thread = thread(owner, id);
        int last = Math.min(thread.getTurnCount(), before - 1);
        return conversations.findByThreadAndTurnNumberBetweenOrderByTurnNumber(thread, last - 24, last);
    }

    Snapshot recent(String owner, UUID id, String question, Instant sent) {
        if (id == null) {
            return new Snapshot(new ConversationSummary(owner, question, sent), new Context("", List.of()));
        }
        // Fetch both from one owner-scoped database snapshot, before calling either model.
        var turns = conversations.recent(id, owner);
        if (turns.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return new Snapshot(turns.getFirst().thread(), context(turns));
    }

    Context summaryBatch(UUID id, String owner, int previous, int through) {
        var turns = conversations.summaryBatch(id, owner, previous, through);
        return turns.size() == through - previous ? context(turns) : null;
    }

    private Context context(List<Conversation> turns) {
        var exchanges = turns.stream().map(c -> new Exchange(c.getSentAt().toString(), c.contextMessage(),
                c.getAnsweredAt().toString(), excerpt(c.getAssistantMessage()))).toList();
        return new Context(turns.getFirst().thread().getSummary(), exchanges);
    }

    private String excerpt(String answer) {
        if (answer.codePointCount(0, answer.length()) <= 2500) return answer;
        return answer.substring(0, answer.offsetByCodePoints(0, 2500)) + "…";
    }

    @Transactional
    public ConversationSummary append(ConversationSummary thread, String question, Instant sent, String answer) {
        return append(thread, Conversation.chat(question, sent, answer, false));
    }

    @Transactional
    public ConversationSummary append(ConversationSummary thread, Conversation turn) {
        // Flush the version check before inserting the next exchange. Model calls run outside this transaction.
        thread.advance(Instant.now());
        var saved = summaries.saveAndFlush(thread);
        turn.attach(saved);
        conversations.save(turn);
        return saved;
    }
}
