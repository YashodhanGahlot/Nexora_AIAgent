package com.example.RAGAiChatBot;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.springframework.http.MediaType;

import java.util.UUID;

@Entity
@Table(name = "conversation_files")
class ConversationFile {
    @Id @GeneratedValue
    private UUID id;
    @Column(nullable = false, length = 32)
    private String contentType;
    @Column(nullable = false, columnDefinition = "bytea")
    private byte[] data;

    protected ConversationFile() {}

    ConversationFile(byte[] data, MediaType type) {
        this.data = data;
        this.contentType = type.toString();
    }

    MediaType type() { return MediaType.parseMediaType(contentType); }
    byte[] bytes() { return data; }
}
