package com.chat.Backend.service;

import com.chat.Backend.entity.User;
import com.chat.Backend.repository.UserRepository;
import com.chat.Backend.websocket.WsBroadcastEvent;
import com.chat.Backend.websocket.WsEvent;
import com.chat.Backend.websocket.WsEventType;
import com.chat.Backend.websocket.WsSessionRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Owns online/offline state. First connect marks online, last disconnect
 * stamps last_seen_at and marks offline; broadcasts are dispatched after commit
 * through an async listener so sockets never hold DB transactions.
 */
@Service
@RequiredArgsConstructor
public class PresenceService {

    private final WsSessionRegistry sessions;
    private final UserRepository users;
    private final ChatCache cache;
    private final ApplicationEventPublisher events;

    @EventListener(ApplicationReadyEvent.class)
    public void resetPresenceOnStartup() {
        int cleared = users.clearOnlineFlags();
        if (cleared > 0) {
            org.slf4j.LoggerFactory.getLogger(PresenceService.class)
                    .info("Cleared stale online flags for {} user(s)", cleared);
        }
    }

    @Transactional
    public void connected(String sessionId, UUID userId) {
        boolean first = sessions.add(sessionId, userId);
        if (!first) {
            return;
        }
        users.findById(userId).ifPresent(u -> {
            u.setOnline(true);
            users.save(u);
            cache.evictUser(userId);
            sendPresenceToPeers(userId,
                    WsEvent.of(WsEventType.USER_ONLINE, null, userId, Map.of("userId", userId)));
        });
    }

    @Transactional
    public void disconnected(String sessionId) {
        WsSessionRegistry.Disconnect d = sessions.remove(sessionId);
        if (d == null || !d.wentOffline()) {
            return;
        }
        users.findById(d.userId()).ifPresent(u -> {
            u.setOnline(false);
            u.setLastSeenAt(Instant.now());
            users.save(u);
            cache.evictUser(d.userId());
            sendPresenceToPeers(d.userId(),
                    WsEvent.of(WsEventType.USER_OFFLINE, null, d.userId(),
                            Map.of("userId", d.userId(), "lastSeenAt", u.getLastSeenAt().toString())));
        });
    }

    private void sendPresenceToPeers(UUID userId, WsEvent event) {
        List<UUID> peers = cache.peerUserIds(userId);
        for (UUID peerId : peers) {
            sendToUser(peerId, event);
        }
    }

    public void broadcastTyping(UUID conversationId, UUID userId, boolean typing) {
        sendToConversation(conversationId,
                WsEvent.of(WsEventType.TYPING, conversationId, userId,
                        Map.of("userId", userId, "typing", typing)));
    }

    public void sendToConversation(UUID conversationId, WsEvent event) {
        events.publishEvent(WsBroadcastEvent.toConversation(conversationId, event));
    }

    public void sendToUser(UUID userId, WsEvent event) {
        events.publishEvent(WsBroadcastEvent.toUser(userId, event));
    }

    // Helper for read-receipt broadcasts that need the user entity inline
    public User getUser(UUID id) {
        return users.findById(id).orElse(null);
    }
}
