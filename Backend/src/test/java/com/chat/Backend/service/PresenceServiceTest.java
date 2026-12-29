package com.chat.Backend.service;

import com.chat.Backend.entity.User;
import com.chat.Backend.repository.UserRepository;
import com.chat.Backend.websocket.WsBroadcastEvent;
import com.chat.Backend.websocket.WsSessionRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PresenceServiceTest {

    @Mock
    WsSessionRegistry sessions;
    @Mock
    UserRepository users;
    @Mock
    ChatCache cache;
    @Mock
    ApplicationEventPublisher events;

    @InjectMocks
    PresenceService presence;

    @Test
    void connectedMarksOnlineAndPublishesEventToPeers() {
        UUID userId = UUID.randomUUID();
        UUID peerId = UUID.randomUUID();
        User user = User.builder().id(userId).email("a@b.c").name("A").build();
        when(sessions.add("s1", userId)).thenReturn(true);
        when(users.findById(userId)).thenReturn(Optional.of(user));
        when(cache.peerUserIds(userId)).thenReturn(List.of(peerId));

        presence.connected("s1", userId);

        assertThat(user.isOnline()).isTrue();
        verify(users).save(user);
        verify(cache).evictUser(userId);
        ArgumentCaptor<WsBroadcastEvent> captor = ArgumentCaptor.forClass(WsBroadcastEvent.class);
        verify(events).publishEvent(captor.capture());
        WsBroadcastEvent broadcast = captor.getValue();
        assertThat(broadcast.userId()).isEqualTo(peerId);
        assertThat(broadcast.event().type()).isEqualTo("USER_ONLINE");
    }

    @Test
    void secondSessionDoesNotRepublishPresence() {
        UUID userId = UUID.randomUUID();
        when(sessions.add("s2", userId)).thenReturn(false);

        presence.connected("s2", userId);

        verifyNoInteractions(users, cache, events);
    }

    @Test
    void broadcastTypingTargetsConversationTopic() {
        UUID conv = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        presence.broadcastTyping(conv, userId, true);

        ArgumentCaptor<WsBroadcastEvent> captor = ArgumentCaptor.forClass(WsBroadcastEvent.class);
        verify(events).publishEvent(captor.capture());
        WsBroadcastEvent broadcast = captor.getValue();
        assertThat(broadcast.conversationId()).isEqualTo(conv);
        assertThat(broadcast.event().type()).isEqualTo("TYPING");
    }
}
