package com.chat.Backend.websocket;

import java.util.UUID;

/** Internal event used to deliver WS broadcasts after the DB transaction commits. */
public record WsBroadcastEvent(WsEvent event, UUID conversationId, UUID userId) {

    public static WsBroadcastEvent toConversation(UUID conversationId, WsEvent event) {
        return new WsBroadcastEvent(event, conversationId, null);
    }

    public static WsBroadcastEvent toUser(UUID userId, WsEvent event) {
        return new WsBroadcastEvent(event, null, userId);
    }
}
