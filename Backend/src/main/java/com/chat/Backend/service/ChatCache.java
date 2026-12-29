package com.chat.Backend.service;

import com.chat.Backend.dto.response.UserResponse;
import com.chat.Backend.entity.ConversationType;
import com.chat.Backend.entity.User;
import com.chat.Backend.mapper.UserMapper;
import com.chat.Backend.repository.ConversationMemberRepository;
import com.chat.Backend.repository.ConversationRepository;
import com.chat.Backend.repository.UserRepository;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Free in-process caches with explicit invalidation. Evictions performed inside a
 * transaction are also re-run after commit so a concurrent reader cannot leave
 * stale values behind.
 */
@Component
@RequiredArgsConstructor
public class ChatCache {

    private final ConversationMemberRepository members;
    private final UserRepository users;
    private final UserMapper userMapper;
    private final ConversationRepository conversations;

    private final Cache<UUID, Set<UUID>> memberIds = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(Duration.ofMinutes(10))
            .build();
    private final Cache<UUID, List<UUID>> peerIds = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(Duration.ofMinutes(2))
            .build();
    private final Cache<UUID, UserResponse> userProfiles = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(Duration.ofSeconds(30))
            .build();
    private final Cache<UUID, ConversationMeta> conversationMeta = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(Duration.ofMinutes(5))
            .build();
    private final Cache<UnreadKey, Long> unreadCounts = Caffeine.newBuilder()
            .maximumSize(50_000)
            .expireAfterWrite(Duration.ofSeconds(15))
            .build();

    public record ConversationMeta(UUID id, ConversationType type, String name, String avatarUrl, Instant updatedAt) {
    }

    private record UnreadKey(UUID conversationId, UUID viewerId) {
    }

    public boolean isMember(UUID conversationId, UUID userId) {
        if (conversationId == null || userId == null) {
            return false;
        }
        return memberIds.get(conversationId,
                id -> Set.copyOf(members.findUserIdsByConversationId(id))).contains(userId);
    }

    public List<UUID> peerUserIds(UUID userId) {
        return peerIds.get(userId, id -> List.copyOf(members.findPeerUserIds(id)));
    }

    /** Returns null when the user does not exist. */
    public UserResponse userProfile(UUID userId) {
        UserResponse cached = userProfiles.getIfPresent(userId);
        if (cached != null) {
            return cached;
        }
        User user = users.findById(userId).orElse(null);
        if (user == null) {
            return null;
        }
        UserResponse dto = userMapper.toResponse(user);
        userProfiles.put(userId, dto);
        return dto;
    }

    /** Returns null when the conversation does not exist. */
    public ConversationMeta conversationMeta(UUID conversationId) {
        return conversationMeta.get(conversationId, id -> conversations.findById(id)
                .map(c -> new ConversationMeta(c.getId(), c.getType(), c.getName(),
                        c.getAvatarUrl(), c.getUpdatedAt()))
                .orElse(null));
    }

    public long unreadCount(UUID conversationId, UUID viewerId, LongSupplier loader) {
        return unreadCounts.get(new UnreadKey(conversationId, viewerId), k -> loader.getAsLong());
    }

    public void evictMembership(UUID conversationId) {
        runAndAfterCommit(() -> {
            memberIds.invalidate(conversationId);
            peerIds.invalidateAll();
            conversationMeta.invalidate(conversationId);
            evictUnreadEntries(conversationId);
        });
    }

    /** Conversation activity or metadata changed for all viewers. */
    public void evictConversation(UUID conversationId) {
        runAndAfterCommit(() -> {
            conversationMeta.invalidate(conversationId);
            evictUnreadEntries(conversationId);
        });
    }

    public void evictUser(UUID userId) {
        runAndAfterCommit(() -> userProfiles.invalidate(userId));
    }

    private void evictUnreadEntries(UUID conversationId) {
        for (UnreadKey key : unreadCounts.asMap().keySet()) {
            if (key.conversationId().equals(conversationId)) {
                unreadCounts.invalidate(key);
            }
        }
    }

    private static void runAndAfterCommit(Runnable action) {
        action.run();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        }
    }
}
