package com.taskboard.messaging.consumer;

import com.taskboard.model.event.BoardCreatedEvent;
import com.taskboard.model.event.CardCreatedEvent;
import com.taskboard.model.event.CardMovedEvent;
import com.taskboard.model.event.CommentAddedEvent;
import com.taskboard.model.event.DomainEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class AnalyticsConsumer {

    private static final String METRIC_KEY_PREFIX = "analytics:";

    private final MessageConverter messageConverter;
    private final StringRedisTemplate redisTemplate;

    @RabbitListener(queues = "${taskboard.rabbitmq.queue.analytics:taskboard.analytics}")
    public void handleEvent(Message message) {
        Object payload = messageConverter.fromMessage(message);
        if (!(payload instanceof DomainEvent event)) {
            log.warn("Unrecognized payload in analytics queue: {}", payload.getClass().getName());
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
        redisTemplate.opsForValue().increment(METRIC_KEY_PREFIX + metricName);
    }

    public long getMetric(String metricName) {
        String value = redisTemplate.opsForValue().get(METRIC_KEY_PREFIX + metricName);
        return value != null ? Long.parseLong(value) : 0;
    }

    public Map<String, Long> getAllMetrics() {
        Map<String, Long> metrics = new HashMap<>();
        ScanOptions options = ScanOptions.scanOptions()
                .match(METRIC_KEY_PREFIX + "*")
                .count(100)
                .build();
        try (Cursor<String> cursor = redisTemplate.scan(options)) {
            while (cursor.hasNext()) {
                String key = cursor.next();
                String value = redisTemplate.opsForValue().get(key);
                String metricName = key.substring(METRIC_KEY_PREFIX.length());
                metrics.put(metricName, value != null ? Long.parseLong(value) : 0);
            }
        } catch (Exception e) {
            log.error("Error scanning Redis analytics metrics: {}", e.getMessage());
        }
        return metrics;
    }
}
