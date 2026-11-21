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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
        return parseCounter(redisTemplate.opsForValue().get(METRIC_KEY_PREFIX + metricName));
    }

    public Map<String, Long> getAllMetrics() {
        List<String> keys = metricKeys();
        if (keys.isEmpty()) {
            return Map.of();
        }

        Map<String, Long> metrics = new LinkedHashMap<>();
        try {
            // One MGET rather than a GET per key: a few hundred metrics otherwise cost a few
            // hundred round trips.
            List<String> values = redisTemplate.opsForValue().multiGet(keys);
            for (int i = 0; i < keys.size(); i++) {
                String value = values == null ? null : values.get(i);
                metrics.put(keys.get(i).substring(METRIC_KEY_PREFIX.length()),
                        parseCounter(value));
            }
        } catch (Exception e) {
            log.error("Error reading Redis analytics metrics: {}", e.getMessage());
        }
        return metrics;
    }

    /**
     * Delete every analytics counter.
     *
     * @return how many keys were removed
     */
    public long resetMetrics() {
        List<String> keys = metricKeys();
        if (keys.isEmpty()) {
            return 0;
        }
        // UNLINK, not DEL: reclaiming the keys happens on a background thread.
        Long removed = redisTemplate.unlink(keys);
        return removed == null ? 0 : removed;
    }

    /**
     * Every analytics key, collected with SCAN. {@code KEYS} would block Redis for the whole
     * sweep, which stalls every other client on a single-threaded server.
     */
    private List<String> metricKeys() {
        ScanOptions options = ScanOptions.scanOptions()
                .match(METRIC_KEY_PREFIX + "*")
                .count(100)
                .build();
        List<String> keys = new ArrayList<>();
        try (Cursor<String> cursor = redisTemplate.scan(options)) {
            while (cursor.hasNext()) {
                keys.add(cursor.next());
            }
        } catch (Exception e) {
            log.error("Error scanning Redis analytics metrics: {}", e.getMessage());
        }
        return keys;
    }

    private static long parseCounter(String value) {
        if (value == null) {
            return 0;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            log.warn("Ignoring non-numeric analytics counter value: {}", value);
            return 0;
        }
    }
}
