package com.example.RAGAiChatBot;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ConversationSummaryRepository extends JpaRepository<ConversationSummary, UUID> {
    Optional<ConversationSummary> findByIdAndOwnerHash(UUID id, String ownerHash);
    List<ConversationSummary> findTop50ByOwnerHashOrderByUpdatedAtDesc(String ownerHash);
}
