package com.example.RAGAiChatBot;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ConversationRepository extends JpaRepository<Conversation, UUID> {
    List<Conversation> findByThreadAndTurnNumberBetweenOrderByTurnNumber(
            ConversationSummary thread, int first, int last);
}
