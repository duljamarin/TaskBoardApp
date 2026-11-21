package com.taskboard.messaging.producer;

import com.taskboard.model.entity.OutboxEvent;
import com.taskboard.model.event.DomainEvent;
import com.taskboard.model.event.DomainEventKind;
import com.taskboard.repository.OutboxEventRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Drains the outbox to RabbitMQ.
 *
 * <p>Each sweep claims a batch of pending rows with {@code FOR UPDATE SKIP LOCKED}, so several
 * instances can run this concurrently without publishing the same event twice. A row that fails
 * to publish keeps its {@code published_at} null and is retried on the next sweep, with the
 * attempt count and last error recorded.
 *
 * <p>Delivery is therefore at-least-once: a crash between the broker accepting a message and the
 * row being marked can republish it. Consumers must tolerate a repeat.
 */
@Slf4j
@Component
public class OutboxRelay {

    private final OutboxEventRepository outboxRepository;
    private final EventPublisher eventPublisher;
    private final ObjectMapper objectMapper;
    private final int batchSize;
    private final int retentionHours;

    public OutboxRelay(OutboxEventRepository outboxRepository,
                       EventPublisher eventPublisher,
                       ObjectMapper objectMapper,
                       @Value("${taskboard.outbox.batch-size:100}") int batchSize,
                       @Value("${taskboard.outbox.retention-hours:24}") int retentionHours) {
        this.outboxRepository = outboxRepository;
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapper;
        this.batchSize = batchSize;
        this.retentionHours = retentionHours;
    }

    @Scheduled(fixedDelayString = "${taskboard.outbox.poll-interval:PT1S}")
    @Transactional
    public void relayPending() {
        List<OutboxEvent> pending =
                outboxRepository.findPendingForUpdate(PageRequest.of(0, batchSize));
        if (pending.isEmpty()) {
            return;
        }

        log.debug("Relaying {} outbox event(s)", pending.size());
        for (OutboxEvent row : pending) {
            relay(row);
        }
    }

    /**
     * Deletes events that have been delivered and are past the retention window.
     */
    @Scheduled(fixedDelayString = "${taskboard.outbox.cleanup-interval:PT1H}")
    @Transactional
    public void purgeDelivered() {
        int deleted = outboxRepository.deletePublishedBefore(
                OffsetDateTime.now().minusHours(retentionHours));
        if (deleted > 0) {
            log.info("Purged {} delivered outbox event(s)", deleted);
        }
    }

    private void relay(OutboxEvent row) {
        row.setAttempts(row.getAttempts() + 1);

        DomainEventKind kind = DomainEventKind.byName(row.getEventKind()).orElse(null);
        if (kind == null) {
            // Written by a build that knows an event type this one does not. Leave it pending
            // rather than discarding someone else's event.
            row.setLastError("Unknown event kind: " + row.getEventKind());
            log.warn("Outbox event {} has unknown kind {}", row.getId(), row.getEventKind());
            return;
        }

        try {
            DomainEvent event = objectMapper.readValue(row.getPayload(), kind.eventClass());
            eventPublisher.publish(event);
            row.setPublishedAt(OffsetDateTime.now());
            row.setLastError(null);
        } catch (Exception e) {
            row.setLastError(e.getMessage());
            log.error("Failed to relay outbox event {} ({}), attempt {}: {}",
                    row.getId(), kind, row.getAttempts(), e.getMessage());
        }
    }
}
