package com.example.RAGAiChatBot;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.UUID;

/** An approved user and assistant exchange, saved together in a single row. */
@Entity
@Table(name = "conversations", uniqueConstraints = @UniqueConstraint(columnNames = {"conversation_id", "turn_number"}))
public class Conversation {
    @Id @GeneratedValue
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "conversation_id")
    private ConversationSummary thread;
    @Column(name = "turn_number", nullable = false)
    private int turnNumber;
    @Column(nullable = false)
    private UUID userMessageId;
    @Column(nullable = false, columnDefinition = "text")
    private String userMessage;
    @Column(nullable = false)
    private Instant sentAt;
    @Column(nullable = false)
    private UUID assistantMessageId;
    @Column(nullable = false, columnDefinition = "text")
    private String assistantMessage;
    @Column(nullable = false)
    private Instant answeredAt;

    protected Conversation() {}

    Conversation(ConversationSummary thread, String question, Instant sent, String answer) {
        this.thread = thread;
        this.turnNumber = thread.getTurnCount();
        this.userMessageId = UUID.randomUUID();
        this.userMessage = question;
        this.sentAt = sent;
        this.assistantMessageId = UUID.randomUUID();
        this.assistantMessage = answer;
        this.answeredAt = thread.getUpdatedAt();
    }

    ConversationSummary thread() { return thread; }
    public UUID getId() { return id; }
    public int getTurnNumber() { return turnNumber; }
    public UUID getUserMessageId() { return userMessageId; }
    public String getUserMessage() { return userMessage; }
    public Instant getSentAt() { return sentAt; }
    public UUID getAssistantMessageId() { return assistantMessageId; }
    public String getAssistantMessage() { return assistantMessage; }
    public Instant getAnsweredAt() { return answeredAt; }
}
