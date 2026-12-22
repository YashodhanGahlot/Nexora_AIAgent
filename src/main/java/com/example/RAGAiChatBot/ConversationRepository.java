package com.example.RAGAiChatBot;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ConversationRepository extends JpaRepository<Conversation, UUID> {
    @EntityGraph(attributePaths = {"image", "pdf"})
    Optional<Conversation> findByIdAndThreadIdAndThreadOwnerHash(UUID id, UUID threadId, String ownerHash);

    @Query("""
            select coalesce(c.image.id, c.pdf.id) from Conversation c
             where c.thread.ownerHash = :owner and (c.image is not null or c.pdf is not null)
            """)
    List<UUID> attachmentIds(String owner);

    @Modifying
    @Query("delete from Conversation c where c.thread.id in (select t.id from ConversationSummary t where t.ownerHash = :owner)")
    void deleteTurns(String owner);

    @Modifying
    @Query("delete from ConversationFile f where f.id in :ids")
    void deleteAttachments(List<UUID> ids);

    // Keep the last turn even just after a summary. Bound the window if a summary is delayed.
    @Query("""
            select c from Conversation c join fetch c.thread t
             where t.id = :id and t.ownerHash = :owner
               and c.turnNumber between t.turnCount - 3 and t.turnCount
               and (c.turnNumber > t.summarizedThrough or c.turnNumber = t.turnCount)
             order by c.turnNumber
            """)
    List<Conversation> recent(UUID id, String owner);

    // Another worker may have finished this batch while a new reply was being written.
    @Query("""
            select c from Conversation c join fetch c.thread t
             where t.id = :id and t.ownerHash = :owner and t.summarizedThrough = :previous
               and c.turnNumber > :previous and c.turnNumber <= :through
             order by c.turnNumber
            """)
    List<Conversation> summaryBatch(UUID id, String owner, int previous, int through);

    List<Conversation> findByThreadAndTurnNumberBetweenOrderByTurnNumber(
            ConversationSummary thread, int first, int last);
}
