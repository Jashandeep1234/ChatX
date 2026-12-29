package com.chat.Backend.service;

import com.chat.Backend.dto.response.UserResponse;
import com.chat.Backend.entity.Conversation;
import com.chat.Backend.entity.ConversationType;
import com.chat.Backend.entity.User;
import com.chat.Backend.mapper.UserMapper;
import com.chat.Backend.repository.ConversationMemberRepository;
import com.chat.Backend.repository.ConversationRepository;
import com.chat.Backend.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChatCacheTest {

    @Mock
    ConversationMemberRepository members;
    @Mock
    UserRepository users;
    @Mock
    UserMapper userMapper;
    @Mock
    ConversationRepository conversations;

    @InjectMocks
    ChatCache cache;

    @Test
    void membershipIsCachedAndEvictionRefetches() {
        UUID conv = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        when(members.findUserIdsByConversationId(conv)).thenReturn(List.of(member));

        assertThat(cache.isMember(conv, member)).isTrue();
        assertThat(cache.isMember(conv, UUID.randomUUID())).isFalse();
        verify(members, times(1)).findUserIdsByConversationId(conv);

        cache.evictMembership(conv);

        assertThat(cache.isMember(conv, member)).isTrue();
        verify(members, times(2)).findUserIdsByConversationId(conv);
        assertThat(cache.isMember(null, member)).isFalse();
    }

    @Test
    void peerIdsAreCachedAndInvalidatedByMembershipChange() {
        UUID user = UUID.randomUUID();
        UUID peer = UUID.randomUUID();
        when(members.findPeerUserIds(user)).thenReturn(List.of(peer));

        assertThat(cache.peerUserIds(user)).containsExactly(peer);
        assertThat(cache.peerUserIds(user)).containsExactly(peer);
        verify(members, times(1)).findPeerUserIds(user);

        cache.evictMembership(UUID.randomUUID());

        assertThat(cache.peerUserIds(user)).containsExactly(peer);
        verify(members, times(2)).findPeerUserIds(user);
    }

    @Test
    void userProfileIsCachedAndEvicted() {
        UUID userId = UUID.randomUUID();
        User u = User.builder().id(userId).email("a@b.c").name("A").build();
        UserResponse response = new UserResponse(userId, "a@b.c", "A", null, null, false);
        when(users.findById(userId)).thenReturn(Optional.of(u));
        when(userMapper.toResponse(u)).thenReturn(response);

        assertThat(cache.userProfile(userId)).isSameAs(response);
        assertThat(cache.userProfile(userId)).isSameAs(response);
        verify(users, times(1)).findById(userId);

        cache.evictUser(userId);

        assertThat(cache.userProfile(userId)).isSameAs(response);
        verify(users, times(2)).findById(userId);
    }

    @Test
    void missingUserIsNotCached() {
        UUID userId = UUID.randomUUID();
        when(users.findById(userId)).thenReturn(Optional.empty());

        assertThat(cache.userProfile(userId)).isNull();
        assertThat(cache.userProfile(userId)).isNull();
        verify(users, times(2)).findById(userId);
    }

    @Test
    void conversationMetaIsCachedAndEvicted() {
        UUID convId = UUID.randomUUID();
        Instant updatedAt = Instant.parse("2026-01-01T00:00:00Z");
        Conversation c = Conversation.builder().id(convId).type(ConversationType.GROUP).name("G").build();
        c.setUpdatedAt(updatedAt);
        when(conversations.findById(convId)).thenReturn(Optional.of(c));

        ChatCache.ConversationMeta meta = cache.conversationMeta(convId);

        assertThat(meta.id()).isEqualTo(convId);
        assertThat(meta.name()).isEqualTo("G");
        assertThat(meta.updatedAt()).isEqualTo(updatedAt);
        assertThat(cache.conversationMeta(convId)).isSameAs(meta);
        verify(conversations, times(1)).findById(convId);

        cache.evictConversation(convId);

        assertThat(cache.conversationMeta(convId)).isEqualTo(meta);
        verify(conversations, times(2)).findById(convId);
    }

    @Test
    void missingConversationReturnsNull() {
        UUID convId = UUID.randomUUID();
        when(conversations.findById(convId)).thenReturn(Optional.empty());

        assertThat(cache.conversationMeta(convId)).isNull();
    }

    @Test
    void unreadCountCachesLoaderAndEvictsForConversationOnly() {
        UUID conv = UUID.randomUUID();
        UUID otherConv = UUID.randomUUID();
        UUID viewer = UUID.randomUUID();
        AtomicInteger loads = new AtomicInteger();
        java.util.function.LongSupplier loader = () -> {
            loads.incrementAndGet();
            return 5L;
        };

        assertThat(cache.unreadCount(conv, viewer, loader)).isEqualTo(5L);
        assertThat(cache.unreadCount(conv, viewer, loader)).isEqualTo(5L);
        assertThat(loads.get()).isEqualTo(1);

        cache.unreadCount(otherConv, viewer, () -> 9L);
        cache.evictConversation(conv);

        assertThat(cache.unreadCount(conv, viewer, loader)).isEqualTo(5L);
        assertThat(loads.get()).isEqualTo(2);
        assertThat(cache.unreadCount(otherConv, viewer, loader)).isEqualTo(9L);
    }

    @Test
    void evictionInsideTransactionIsRepeatedAfterCommit() {
        UUID userId = UUID.randomUUID();
        User u = User.builder().id(userId).email("a@b.c").name("A").build();
        UserResponse response = new UserResponse(userId, "a@b.c", "A", null, null, false);
        when(users.findById(userId)).thenReturn(Optional.of(u));
        when(userMapper.toResponse(u)).thenReturn(response);

        TransactionSynchronizationManager.initSynchronization();
        try {
            cache.evictUser(userId);
            assertThat(cache.userProfile(userId)).isSameAs(response);
            verify(users, times(1)).findById(userId);

            List<TransactionSynchronization> syncs =
                    new ArrayList<>(TransactionSynchronizationManager.getSynchronizations());
            assertThat(syncs).hasSize(1);
            syncs.forEach(TransactionSynchronization::afterCommit);

            assertThat(cache.userProfile(userId)).isSameAs(response);
            verify(users, times(2)).findById(userId);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
