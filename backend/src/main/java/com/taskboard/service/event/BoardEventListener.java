package com.taskboard.service.event;

import com.taskboard.messaging.producer.EventPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * Centralized handler for post-commit side effects: WebSocket broadcasts and RabbitMQ publishing.
 * Replaces the scattered TransactionHooks.afterCommit() calls and direct SimpMessagingTemplate
 * injections across services.
 *
 * <p>Each event translates itself into its integration event via
 * {@link IntegrationEventSource#toDomainEvent()}, so this class only decides <em>where</em> each
 * event goes, not how to copy it.
 *
 * <p>All methods use @TransactionalEventListener which defaults to AFTER_COMMIT phase.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BoardEventListener {

    private final SimpMessagingTemplate messagingTemplate;
    private final EventPublisher eventPublisher;

    @TransactionalEventListener
    public void onCardCreated(CardCreatedAppEvent event) {
        eventPublisher.publish(event.toDomainEvent());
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
        eventPublisher.publish(event.toDomainEvent());
        sendBoardUpdate(event.boardId(), "CARD_MOVED", Map.of(
                "card", event.cardDTO(),
                "fromListId", event.fromListId(),
                "toListId", event.toListId()));
    }

    @TransactionalEventListener
    public void onBoardCreated(BoardCreatedAppEvent event) {
        eventPublisher.publish(event.toDomainEvent());
    }

    @TransactionalEventListener
    public void onCommentAdded(CommentAddedAppEvent event) {
        eventPublisher.publish(event.toDomainEvent());

        // Broadcast to both the board and the card topic.
        Map<String, Object> message = buildMessage("COMMENT_ADDED", event.commentDTO());
        message.put("cardId", event.cardId());
        sendToTopic("/topic/board/" + event.boardId(), message);
        sendToTopic("/topic/card/" + event.cardId(), message);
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
