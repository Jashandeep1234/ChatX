package com.chat.Backend.repository;

import com.chat.Backend.entity.Message;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MessageRepository extends JpaRepository<Message, UUID> {

    // Newest-first page (initial load)
    @EntityGraph(attributePaths = {"sender", "conversation"})
    List<Message> findByConversationIdOrderByCreatedAtDescIdDesc(UUID conversationId, Pageable pageable);

    // Cursor page: messages older than cursor
    @EntityGraph(attributePaths = {"sender", "conversation"})
    List<Message> findByConversationIdAndCreatedAtLessThanOrderByCreatedAtDescIdDesc(
            UUID conversationId, Instant cursor, Pageable pageable);

    // Stable cursor page: strictly before (cursorTime, cursorId) in DESC order
    @EntityGraph(attributePaths = {"sender", "conversation"})
    @Query("SELECT m FROM Message m WHERE m.conversation.id = :convId AND " +
           "(m.createdAt < :cursorTime OR (m.createdAt = :cursorTime AND m.id < :cursorId)) " +
           "ORDER BY m.createdAt DESC, m.id DESC")
    List<Message> findPageBefore(@Param("convId") UUID convId,
                                 @Param("cursorTime") Instant cursorTime,
                                 @Param("cursorId") UUID cursorId,
                                 Pageable pageable);

    @EntityGraph(attributePaths = {"sender", "conversation"})
    Optional<Message> findFirstByConversationIdOrderByCreatedAtDescIdDesc(UUID conversationId);

    // Latest message for each conversation in one query (batch listMine)
    @EntityGraph(attributePaths = {"sender", "conversation"})
    @Query("SELECT m FROM Message m WHERE m.conversation.id IN :convIds AND NOT EXISTS (" +
           "SELECT n.id FROM Message n WHERE n.conversation.id = m.conversation.id AND " +
           "(n.createdAt > m.createdAt OR (n.createdAt = m.createdAt AND n.id > m.id)))")
    List<Message> findLatestByConversationIds(@Param("convIds") Collection<UUID> convIds);

    // Unread counts for a page of conversations in one query
    @Query("SELECT m.conversation.id, COUNT(m) FROM Message m, ConversationMember cm " +
           "WHERE cm.conversation.id = m.conversation.id AND cm.user.id = :userId " +
           "AND m.conversation.id IN :convIds AND m.deleted = false " +
           "AND (m.sender IS NULL OR m.sender.id <> :userId) " +
           "AND (cm.lastReadMessageId IS NULL " +
           "OR NOT EXISTS (SELECT lr.id FROM Message lr WHERE lr.id = cm.lastReadMessageId) " +
           "OR m.createdAt > (SELECT lr.createdAt FROM Message lr WHERE lr.id = cm.lastReadMessageId)) " +
           "GROUP BY m.conversation.id")
    List<Object[]> countUnreadForConversations(@Param("convIds") Collection<UUID> convIds,
                                               @Param("userId") UUID userId);

    // Unread = messages created after member's last-read message timestamp, excluding own messages
    @Query("SELECT COUNT(m) FROM Message m WHERE m.conversation.id = :convId " +
           "AND m.deleted = false AND m.createdAt > :since " +
           "AND (m.sender IS NULL OR m.sender.id <> :userId)")
    long countUnread(@Param("convId") UUID convId, @Param("since") Instant since, @Param("userId") UUID userId);

    @Query("SELECT COUNT(m) FROM Message m WHERE m.conversation.id = :convId " +
           "AND m.deleted = false AND (m.sender IS NULL OR m.sender.id <> :userId)")
    long countUnreadNoCursor(@Param("convId") UUID convId, @Param("userId") UUID userId);

    List<Message> findByConversationIdAndIdGreaterThan(UUID conversationId, UUID messageId);

    @Modifying
    @Query("UPDATE Message m SET m.status = com.chat.Backend.entity.MessageStatus.READ " +
           "WHERE m.conversation.id = :convId AND m.createdAt <= :cutoff " +
           "AND m.deleted = false AND m.status <> com.chat.Backend.entity.MessageStatus.READ " +
           "AND (m.sender IS NULL OR m.sender.id <> :userId)")
    int markReadUpTo(@Param("convId") UUID convId, @Param("cutoff") Instant cutoff, @Param("userId") UUID userId);
}
