package com.example.RAGAiChatBot;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

/** One rolling summary per thread. Its ID is the stable conversation ID. */
@Entity
@Table(name = "conversation_summaries", indexes = @Index(columnList = "owner_hash, updated_at"))
public class ConversationSummary {
    @Id @GeneratedValue
    private UUID id;
    @Version
    private long version;
    @Column(name = "owner_hash", nullable = false, updatable = false, length = 64)
    private String ownerHash;
    @Column(nullable = false, length = 128)
    private String title;
    @Column(nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    private int turnCount;
    @Column(nullable = false, length = 1200)
    private String summary = "";
    private int summarizedThrough;
    private Instant summarizedAt;

    protected ConversationSummary() {}

    ConversationSummary(String ownerHash, String question, Instant sent) {
        this.ownerHash = ownerHash;
        this.createdAt = sent;
        this.title = question.codePointCount(0, question.length()) <= 64 ? question
                : question.substring(0, question.offsetByCodePoints(0, 64));
    }

    void advance(Instant answered) {
        turnCount++;
        updatedAt = answered;
    }

    void summarize(String text, int through) {
        this.summary = text;
        this.summarizedThrough = through;
        this.summarizedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getTitle() { return title; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public int getTurnCount() { return turnCount; }
    public String getSummary() { return summary; }
    public int getSummarizedThrough() { return summarizedThrough; }
    public Instant getSummarizedAt() { return summarizedAt; }
}
