package com.example.RAGAiChatBot;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.UUID;

/** One approved chat exchange or successfully generated file. */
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

    // Keep binary content out of chat history, model prompts and summary queries.
    @OneToOne(fetch = FetchType.LAZY, cascade = CascadeType.ALL, orphanRemoval = true)
    private ConversationFile image;
    @Column(length = 24)
    private String imageStyle;
    @Column(columnDefinition = "text")
    private String transcript;
    @OneToOne(fetch = FetchType.LAZY, cascade = CascadeType.ALL, orphanRemoval = true)
    private ConversationFile pdf;

    protected Conversation() {}

    private Conversation(String question, Instant sent, String answer) {
        this.userMessageId = UUID.randomUUID();
        this.userMessage = question;
        this.sentAt = sent;
        this.assistantMessageId = UUID.randomUUID();
        this.assistantMessage = answer;
    }

    static Conversation chat(String question, Instant sent, String answer, boolean transcribed) {
        var turn = new Conversation(question, sent, answer);
        if (transcribed) turn.transcript = question;
        return turn;
    }

    static Conversation image(String prompt, Instant sent, String style, TextToImageService.Image result) {
        var turn = new Conversation(prompt, sent, "Generated an image from the supplied prompt.");
        turn.image = new ConversationFile(result.bytes(), result.type());
        turn.imageStyle = style;
        return turn;
    }

    static Conversation pdf(String text, Instant sent, byte[] bytes) {
        var turn = new Conversation(text, sent, "Created a PDF from the supplied text.");
        turn.pdf = new ConversationFile(bytes, MediaType.APPLICATION_PDF);
        return turn;
    }

    void attach(ConversationSummary thread) {
        this.thread = thread;
        this.turnNumber = thread.getTurnCount();
        this.answeredAt = thread.getUpdatedAt();
    }

    String contextMessage() {
        if (image != null) return "Image prompt (style: " + imageStyle + ")\n" + userMessage;
        if (pdf != null) return "PDF source text\n" + userMessage;
        if (transcript != null) return "Submitted voice transcript\n" + transcript;
        return userMessage;
    }

    ConversationFile file() { return image != null ? image : pdf; }
    public String getAttachmentType() { return image != null ? "image" : pdf != null ? "pdf" : null; }
    public String getImageStyle() { return imageStyle; }
    public boolean isTranscribed() { return transcript != null; }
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
