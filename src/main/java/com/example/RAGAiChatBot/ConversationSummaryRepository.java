package com.example.RAGAiChatBot;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ConversationSummaryRepository extends JpaRepository<ConversationSummary, UUID> {
    Optional<ConversationSummary> findByIdAndOwnerHash(UUID id, String ownerHash);
    List<ConversationMemory.Listing> findTop50ByOwnerHashOrderByUpdatedAtDesc(String ownerHash);

    @Modifying
    @Query("delete from ConversationSummary t where t.ownerHash = :owner")
    void deleteThreads(String owner);

    // Summary progress is independent of the optimistic version for new turns.
    @Transactional
    @Modifying
    @Query("""
            update ConversationSummary s
               set s.summary = :text, s.summarizedThrough = :through, s.summarizedAt = :now
             where s.id = :id and s.ownerHash = :owner
               and s.summarizedThrough = :previous and s.turnCount >= :through
            """)
    int updateSummary(UUID id, String owner, int previous, int through, String text, Instant now);
}
