package com.taskboard.messaging.consumer;

import com.taskboard.model.event.BoardCreatedEvent;
import com.taskboard.model.event.CardCreatedEvent;
import com.taskboard.model.event.CardMovedEvent;
import com.taskboard.model.event.CommentAddedEvent;
import com.taskboard.model.event.DomainEvent;
import com.taskboard.service.AnalyticsMetricStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.stereotype.Component;

/**
 * Keeps the analytics counters up to date from the message queue.
 *
 * <p>Writes only. Reading the counters back is {@code AnalyticsService}'s job — this class used to
 * do both, which left a REST controller depending on a {@code @RabbitListener}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnalyticsConsumer {

    /** Identifies this consumer's deduplication claims. Changing it replays every event once. */
    private static final String CONSUMER_NAME = "analytics";

    private final MessageConverter messageConverter;
    private final AnalyticsMetricStore metricStore;
    private final ConsumedEventGuard consumedEventGuard;

    @RabbitListener(queues = "${taskboard.rabbitmq.queue.analytics:taskboard.analytics}")
    public void handleEvent(Message message) {
        Object payload = messageConverter.fromMessage(message);
        if (!(payload instanceof DomainEvent event)) {
            log.warn("Unrecognized payload in analytics queue: {}",
                    payload == null ? "null" : payload.getClass().getName());
            return;
        }

        // The counters are INCR-based and so not idempotent: without this, a redelivery of the
        // same event counts twice.
        if (!consumedEventGuard.claim(CONSUMER_NAME, message.getMessageProperties().getMessageId())) {
            return;
        }

        log.debug("Analytics consumer received: {}", event.getClass().getSimpleName());

        switch (event) {
            case CardMovedEvent e -> handleCardMoved(e);
            case CardCreatedEvent e -> handleCardCreated(e);
            case BoardCreatedEvent e -> handleBoardCreated(e);
            // Comments are not bound to the analytics queue; ignore if that ever changes.
            case CommentAddedEvent e -> log.debug("Ignoring comment event {} in analytics", e.commentId());
        }
    }

    private void handleCardMoved(CardMovedEvent event) {
        incrementMetric("cards_moved_total");
        incrementMetric("cards_moved_board_" + event.boardId());
        if (event.movedByUserId() != null) {
            incrementMetric("cards_moved_by_user_" + event.movedByUserId());
        }
        log.info("Analytics: Card move {} -> {} (total: {})",
                event.fromListName(), event.toListName(), getMetric("cards_moved_total"));
    }

    private void handleCardCreated(CardCreatedEvent event) {
        incrementMetric("cards_created_total");
        incrementMetric("cards_created_board_" + event.boardId());
        incrementMetric("cards_created_priority_" + event.priority().name().toLowerCase());
        if (event.createdByUserId() != null) {
            incrementMetric("cards_created_by_user_" + event.createdByUserId());
        }
        log.info("Analytics: Card created '{}' (total: {})",
                event.cardTitle(), getMetric("cards_created_total"));
    }

    private void handleBoardCreated(BoardCreatedEvent event) {
        incrementMetric("boards_created_total");
        if (event.createdByUserId() != null) {
            incrementMetric("boards_created_by_user_" + event.createdByUserId());
        }
        log.info("Analytics: Board created '{}' (total: {})",
                event.boardName(), getMetric("boards_created_total"));
    }

    private void incrementMetric(String metricName) {
        metricStore.increment(metricName);
    }

    private long getMetric(String metricName) {
        return metricStore.get(metricName);
    }
}
