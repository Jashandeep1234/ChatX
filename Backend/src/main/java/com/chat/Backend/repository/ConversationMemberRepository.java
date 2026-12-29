package com.chat.Backend.repository;

import com.chat.Backend.entity.ConversationMember;
import com.chat.Backend.entity.MemberRole;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ConversationMemberRepository extends JpaRepository<ConversationMember, UUID> {

    Optional<ConversationMember> findByConversationIdAndUserId(UUID conversationId, UUID userId);

    @EntityGraph(attributePaths = "user")
    List<ConversationMember> findByConversationId(UUID conversationId);

    @EntityGraph(attributePaths = {"user", "conversation"})
    List<ConversationMember> findByConversationIdIn(Collection<UUID> conversationIds);

    @EntityGraph(attributePaths = "conversation")
    List<ConversationMember> findByUserId(UUID userId);

    boolean existsByConversationIdAndUserId(UUID conversationId, UUID userId);

    long countByConversationId(UUID conversationId);

    long countByConversationIdAndRole(UUID conversationId, MemberRole role);

    Optional<ConversationMember> findFirstByConversationIdAndRoleOrderByJoinedAtAsc(UUID conversationId, MemberRole role);

    // Oldest remaining member, used for admin promotion when last admin leaves
    Optional<ConversationMember> findFirstByConversationIdOrderByJoinedAtAsc(UUID conversationId);

    void deleteByConversationIdAndUserId(UUID conversationId, UUID userId);

    @Query("SELECT DISTINCT m2.user.id FROM ConversationMember m1, ConversationMember m2 "
            + "WHERE m1.conversation.id = m2.conversation.id "
            + "AND m1.user.id = :userId AND m2.user.id <> :userId")
    List<UUID> findPeerUserIds(@Param("userId") UUID userId);

    @Query("SELECT m.user.id FROM ConversationMember m WHERE m.conversation.id = :conversationId")
    List<UUID> findUserIdsByConversationId(@Param("conversationId") UUID conversationId);
}
