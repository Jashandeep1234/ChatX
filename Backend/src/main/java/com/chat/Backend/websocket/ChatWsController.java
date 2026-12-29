package com.chat.Backend.websocket;

import com.chat.Backend.dto.request.MarkReadRequest;
import com.chat.Backend.dto.request.SendMessageRequest;
import com.chat.Backend.entity.MessageType;
import com.chat.Backend.service.ChatCache;
import com.chat.Backend.service.MessageService;
import com.chat.Backend.service.PresenceService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Controller;

import java.util.List;
import java.util.UUID;

/** STOMP handlers: /app/chat.send, /app/chat.typing, /app/chat.read. */
@Controller
@RequiredArgsConstructor
public class ChatWsController {

    private static final Logger log = LoggerFactory.getLogger(ChatWsController.class);

    private final MessageService messages;
    private final PresenceService presence;
    private final ChatCache cache;

    public record WsSendPayload(
            @NotNull UUID conversationId,
            String content,
            MessageType type,
            UUID replyToId,
            List<UUID> attachmentIds) {
    }

    public record WsTypingPayload(@NotNull UUID conversationId, boolean typing) {
    }

    public record WsReadPayload(@NotNull UUID conversationId, @NotNull UUID messageId) {
    }

    @MessageMapping("/chat.send")
    public void send(@Valid WsSendPayload payload, SimpMessageHeaderAccessor headers) {
        UUID userId = principal(headers);
        messages.send(userId, payload.conversationId(), new SendMessageRequest(
                payload.content(), payload.type(), payload.replyToId(), payload.attachmentIds()));
    }

    @MessageMapping("/chat.typing")
    public void typing(@Valid WsTypingPayload payload, SimpMessageHeaderAccessor headers) {
        UUID userId = principal(headers);
        if (!cache.isMember(payload.conversationId(), userId)) {
            return;
        }
        presence.broadcastTyping(payload.conversationId(), userId, payload.typing());
    }

    @MessageMapping("/chat.read")
    public void read(@Valid WsReadPayload payload, SimpMessageHeaderAccessor headers) {
        UUID userId = principal(headers);
        messages.markRead(userId, payload.conversationId(), new MarkReadRequest(payload.messageId()));
    }

    @MessageExceptionHandler
    public void handleException(Exception e) {
        log.warn("WebSocket handler error: {}", e.getMessage(), e);
    }

    private UUID principal(SimpMessageHeaderAccessor headers) {
        if (headers.getUser() instanceof UsernamePasswordAuthenticationToken auth
                && auth.getPrincipal() instanceof UUID id) {
            return id;
        }
        throw new IllegalStateException("Not authenticated");
    }
}
