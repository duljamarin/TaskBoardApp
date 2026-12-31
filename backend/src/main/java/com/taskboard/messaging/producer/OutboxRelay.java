package com.taskboard.messaging.producer;

import com.taskboard.model.entity.OutboxEvent;
import com.taskboard.model.event.DomainEvent;
import com.taskboard.model.event.DomainEventKind;
import com.taskboard.repository.ConsumedEventRepository;
import com.taskboard.repository.OutboxEventRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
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
 * row being marked can republish it. Consumers deduplicate on the event id — see
 * {@code ConsumedEventGuard}.
 *
 * <p>A sweep stops once it has spent {@code taskboard.outbox.batch-budget}, so a broker that stops
 * confirming cannot hold a batch of row locks and a pooled connection for minutes. What it does not
 * reach stays pending for the next sweep.
 *
 * <p>After {@code taskboard.outbox.max-attempts} failures a row is parked by setting
 * {@code failed_at}, which takes it out of the pending query. Without that cap a payload that can
 * never be deserialized was retried every second indefinitely.
 */
@Slf4j
@Component
public class OutboxRelay {

    private final OutboxEventRepository outboxRepository;
    private final ConsumedEventRepository consumedEventRepository;
    private final EventPublisher eventPublisher;
    private final ObjectMapper objectMapper;
    private final int batchSize;
    private final Duration batchBudget;
    private final int retentionHours;
    private final int maxAttempts;

    public OutboxRelay(OutboxEventRepository outboxRepository,
                       ConsumedEventRepository consumedEventRepository,
                       EventPublisher eventPublisher,
                       ObjectMapper objectMapper,
                       @Value("${taskboard.outbox.batch-size:20}") int batchSize,
                       @Value("${taskboard.outbox.batch-budget:PT2S}") Duration batchBudget,
                       @Value("${taskboard.outbox.retention-hours:24}") int retentionHours,
                       @Value("${taskboard.outbox.max-attempts:10}") int maxAttempts) {
        this.outboxRepository = outboxRepository;
        this.consumedEventRepository = consumedEventRepository;
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapper;
        this.batchSize = batchSize;
        this.batchBudget = batchBudget;
        this.retentionHours = retentionHours;
        this.maxAttempts = maxAttempts;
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

        // Every row in this batch is held `FOR UPDATE` until the transaction commits, and each
        // publish blocks on the template's retries plus the confirm wait. A broker that accepts
        // connections but stops confirming would otherwise keep the whole batch locked — and a
        // pooled connection with it — for as long as that takes. Rows left unpublished keep
        // `published_at` null and are picked up by the next sweep, so stopping early loses nothing.
        long deadline = System.nanoTime() + batchBudget.toNanos();
        int relayed = 0;
        for (OutboxEvent row : pending) {
            relay(row);
            relayed++;
            if (relayed < pending.size() && System.nanoTime() - deadline >= 0) {
                log.warn("Outbox batch budget of {} spent after {} of {} event(s); "
                                + "leaving the rest for the next sweep",
                        batchBudget, relayed, pending.size());
                break;
            }
        }
    }

    /**
     * Deletes events that have been delivered and are past the retention window, along with the
     * consumer claims for them — a claim only has to outlive the window in which the same event
     * could still be redelivered.
     */
    @Scheduled(fixedDelayString = "${taskboard.outbox.cleanup-interval:PT1H}")
    @Transactional
    public void purgeDelivered() {
        OffsetDateTime cutoff = OffsetDateTime.now().minusHours(retentionHours);

        int deleted = outboxRepository.deletePublishedBefore(cutoff);
        if (deleted > 0) {
            log.info("Purged {} delivered outbox event(s)", deleted);
        }

        int claims = consumedEventRepository.deleteConsumedBefore(cutoff);
        if (claims > 0) {
            log.info("Purged {} consumed-event claim(s)", claims);
        }

        long parked = outboxRepository.countByFailedAtIsNotNull();
        if (parked > 0) {
            // Nothing retries these; they need a human.
            log.error("{} outbox event(s) remain parked after exhausting {} attempts",
                    parked, maxAttempts);
        }
    }

    private void relay(OutboxEvent row) {
        row.setAttempts(row.getAttempts() + 1);

        DomainEventKind kind = DomainEventKind.byName(row.getEventKind()).orElse(null);
        if (kind == null) {
            // Written by a build that knows an event type this one does not. Leave it pending
            // rather than discarding someone else's event, and do not count it against the attempt
            // cap — a deploy of the newer build should still deliver it.
            row.setAttempts(row.getAttempts() - 1);
            row.setLastError("Unknown event kind: " + row.getEventKind());
            log.warn("Outbox event {} has unknown kind {}", row.getId(), row.getEventKind());
            return;
        }

        try {
            DomainEvent event = objectMapper.readValue(row.getPayload(), kind.eventClass());
            // The row id, not a per-attempt value: a republished row must look like the same event
            // to consumers, which is what makes their deduplication work.
            eventPublisher.publish(event, String.valueOf(row.getId()));
            row.setPublishedAt(OffsetDateTime.now());
            row.setLastError(null);
        } catch (Exception e) {
            row.setLastError(e.getMessage());
            if (row.getAttempts() >= maxAttempts) {
                // Park it. A payload that cannot be deserialized will never succeed, and retrying
                // it every second forever buries real failures in the log.
                row.setFailedAt(OffsetDateTime.now());
                log.error("Giving up on outbox event {} ({}) after {} attempts: {}",
                        row.getId(), kind, row.getAttempts(), e.getMessage(), e);
            } else {
                log.error("Failed to relay outbox event {} ({}), attempt {} of {}: {}",
                        row.getId(), kind, row.getAttempts(), maxAttempts, e.getMessage());
            }
        }
    }
}
