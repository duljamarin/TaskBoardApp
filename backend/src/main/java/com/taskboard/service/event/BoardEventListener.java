package com.taskboard.service.event;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * Broadcasts committed changes to WebSocket subscribers.
 *
 * <p>Only WebSocket fan-out lives here. Delivery to the message bus is handled by
 * {@code OutboxRecorder}, which records the integration event inside the originating transaction,
 * and {@code OutboxRelay}, which publishes it; side effects that write to the database live in
 * {@link NotificationEventListener}, which needs a transaction of its own.
 *
 * <p>All methods use @TransactionalEventListener which defaults to AFTER_COMMIT phase, so nothing
 * is broadcast for a change that rolled back.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BoardEventListener {

    private final SimpMessagingTemplate messagingTemplate;

    @TransactionalEventListener
    public void onCardCreated(CardCreatedAppEvent event) {
        sendBoardUpdate(event.boardId(), "CARD_CREATED", event.cardDTO());
    }

    @TransactionalEventListener
    public void onCardUpdated(CardUpdatedAppEvent event) {
        sendBoardUpdate(event.boardId(), "CARD_UPDATED", event.cardDTO());
    }

    @TransactionalEventListener
    public void onCardDeleted(CardDeletedAppEvent event) {
        sendBoardUpdate(event.boardId(), "CARD_DELETED", Map.of(
                "cardId", event.cardId(),
                "listId", event.listId()));
    }

    @TransactionalEventListener
    public void onCardMoved(CardMovedAppEvent event) {
        sendBoardUpdate(event.boardId(), "CARD_MOVED", Map.of(
                "card", event.cardDTO(),
                "fromListId", event.fromListId(),
                "toListId", event.toListId()));
    }

    @TransactionalEventListener
    public void onCommentAdded(CommentAddedAppEvent event) {
        // Broadcast to both the board and the card topic.
        Map<String, Object> message = buildMessage("COMMENT_ADDED", event.commentDTO());
        message.put("cardId", event.cardId());
        sendToTopic("/topic/board/" + event.boardId(), message);
        sendToTopic("/topic/card/" + event.cardId(), message);
    }

    /**
     * Delivers a persisted notification to its recipient once the write has committed.
     */
    @TransactionalEventListener
    public void onNotificationCreated(NotificationCreatedAppEvent event) {
        sendToTopic("/topic/notifications/" + event.userId(), event.notification());
    }

    private void sendBoardUpdate(Long boardId, String eventType, Object data) {
        sendToTopic("/topic/board/" + boardId, buildMessage(eventType, data));
    }

    private Map<String, Object> buildMessage(String eventType, Object data) {
        Map<String, Object> message = new HashMap<>();
        message.put("type", eventType);
        message.put("data", data);
        message.put("timestamp", LocalDateTime.now());
        return message;
    }

    private void sendToTopic(String destination, Object message) {
        try {
            messagingTemplate.convertAndSend(destination, message);
            log.debug("Sent WebSocket update to {}", destination);
        } catch (Exception e) {
            log.error("Failed to send WebSocket update to {}: {}", destination, e.getMessage());
        }
    }
}
