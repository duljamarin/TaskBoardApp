package com.taskboard.messaging.consumer;

import com.taskboard.model.entity.NotificationType;
import com.taskboard.model.event.BoardCreatedEvent;
import com.taskboard.model.event.CardCreatedEvent;
import com.taskboard.model.event.CardMovedEvent;
import com.taskboard.model.event.CommentAddedEvent;
import com.taskboard.model.event.DomainEvent;
import com.taskboard.repository.CardRepository;
import com.taskboard.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationConsumer {

    /** Identifies this consumer's deduplication claims. Changing it replays every event once. */
    private static final String CONSUMER_NAME = "notifications";

    private final NotificationService notificationService;
    private final CardRepository cardRepository;
    private final MessageConverter messageConverter;
    private final ConsumedEventGuard consumedEventGuard;

    @RabbitListener(queues = "${taskboard.rabbitmq.queue.notifications:taskboard.notifications}")
    public void handleEvent(Message message) {
        Object payload = messageConverter.fromMessage(message);
        if (!(payload instanceof DomainEvent event)) {
            log.warn("Unrecognized payload in notifications queue: {}",
                    payload == null ? "null" : payload.getClass().getName());
            return;
        }

        // Notifications are rows, not counters: without this, a redelivery gives the recipient the
        // same notification twice.
        if (!consumedEventGuard.claim(CONSUMER_NAME, message.getMessageProperties().getMessageId())) {
            return;
        }

        log.debug("Notification consumer received: {}", event.getClass().getSimpleName());

        switch (event) {
            case CardMovedEvent e -> handleCardMoved(e);
            case CardCreatedEvent e -> handleCardCreated(e);
            case CommentAddedEvent e -> handleCommentAdded(e);
            case BoardCreatedEvent e ->
                    log.info("Board '{}' created by '{}'", e.boardName(), e.createdByUsername());
        }
    }

    private void handleCardMoved(CardMovedEvent event) {
        log.info("Card '{}' moved from '{}' to '{}'",
                event.cardTitle(), event.fromListName(), event.toListName());

        notifyAssignee(event.cardId(), event.movedByUserId(),
                NotificationType.CARD_MOVED,
                "Card moved",
                "'%s' was moved from '%s' to '%s'".formatted(
                        event.cardTitle(), event.fromListName(), event.toListName()),
                event.cardId(), "CARD");
    }

    private void handleCardCreated(CardCreatedEvent event) {
        log.info("Card '{}' created, assignedTo={}, createdBy={}",
                event.cardTitle(), event.assignedToUserId(), event.createdByUserId());

        if (event.assignedToUserId() != null
                && !event.assignedToUserId().equals(event.createdByUserId())) {
            notificationService.createNotification(
                    event.assignedToUserId(),
                    NotificationType.CARD_ASSIGNED,
                    "Card assigned to you",
                    "You were assigned to '%s' in board '%s'".formatted(
                            event.cardTitle(), event.boardName()),
                    event.cardId(), "CARD");
        }
    }

    private void handleCommentAdded(CommentAddedEvent event) {
        log.info("'{}' commented on card '{}'", event.authorUsername(), event.cardTitle());

        notifyAssignee(event.cardId(), event.authorId(),
                NotificationType.COMMENT_ADDED,
                "New comment",
                "'%s' commented on '%s'".formatted(event.authorUsername(), event.cardTitle()),
                event.commentId(), "COMMENT");
    }

    /**
     * Notify the card's assignee, unless they are the user who triggered the event.
     */
    private void notifyAssignee(Long cardId, Long actingUserId, NotificationType type,
                                String title, String message, Long referenceId, String referenceType) {
        cardRepository.findByIdWithDetails(cardId).ifPresent(card -> {
            if (card.getAssignedTo() != null
                    && !card.getAssignedTo().getId().equals(actingUserId)) {
                notificationService.createNotification(
                        card.getAssignedTo().getId(), type, title, message, referenceId, referenceType);
            }
        });
    }
}
