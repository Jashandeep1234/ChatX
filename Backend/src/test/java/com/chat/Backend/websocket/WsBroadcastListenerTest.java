package com.chat.Backend.websocket;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WsBroadcastListenerTest {

    @Mock
    SimpMessagingTemplate broker;

    @InjectMocks
    WsBroadcastListener listener;

    private final WsEvent event = WsEvent.of(WsEventType.MESSAGE_NEW, UUID.randomUUID(),
            UUID.randomUUID(), Map.of("conversationId", UUID.randomUUID()));

    @Test
    void conversationBroadcastGoesToConversationTopic() {
        UUID convId = UUID.randomUUID();
        listener.onBroadcast(WsBroadcastEvent.toConversation(convId, event));

        verify(broker).convertAndSend("/topic/conversation/" + convId, event);
        verify(broker, never()).convertAndSendToUser(anyString(), anyString(), any());
    }

    @Test
    void userBroadcastGoesToUserQueue() {
        UUID userId = UUID.randomUUID();
        listener.onBroadcast(WsBroadcastEvent.toUser(userId, event));

        verify(broker).convertAndSendToUser(userId.toString(), "/queue/messages", event);
        verify(broker, never()).convertAndSend(anyString(), eq(event));
    }

    @Test
    void brokerExceptionsAreSwallowed() {
        UUID convId = UUID.randomUUID();
        doThrow(new RuntimeException("broker down"))
                .when(broker).convertAndSend("/topic/conversation/" + convId, event);

        assertThatCode(() -> listener.onBroadcast(WsBroadcastEvent.toConversation(convId, event)))
                .doesNotThrowAnyException();
    }
}
