package com.chat.Backend.websocket;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Runs on a dedicated executor after the surrounding transaction commits. */
@Component
@RequiredArgsConstructor
public class WsBroadcastListener {

    private static final Logger log = LoggerFactory.getLogger(WsBroadcastListener.class);

    private final SimpMessagingTemplate broker;

    @Async("wsBroadcastExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onBroadcast(WsBroadcastEvent event) {
        try {
            if (event.userId() != null) {
                broker.convertAndSendToUser(event.userId().toString(), "/queue/messages", event.event());
            } else if (event.conversationId() != null) {
                broker.convertAndSend("/topic/conversation/" + event.conversationId(), event.event());
            }
        } catch (Exception e) {
            log.warn("Failed to deliver WS broadcast: {}", e.getMessage());
        }
    }
}
