package com.taskboard.messaging;

import com.taskboard.messaging.consumer.ConsumedEventGuard;
import com.taskboard.model.entity.OutboxEvent;
import com.taskboard.repository.ConsumedEventRepository;
import com.taskboard.repository.OutboxEventRepository;
import com.taskboard.support.PostgresIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers the delivery guarantees added around the outbox, against the real schema.
 *
 * <p>None of this is reachable on H2: the pending query uses {@code FOR UPDATE SKIP LOCKED}, and
 * the {@code consumed_events} table and {@code outbox_events.failed_at} column come from migration
 * V16, which the H2 profile never runs.
 */
class OutboxDeliveryIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    private OutboxEventRepository outboxRepository;

    @Autowired
    private ConsumedEventRepository consumedEventRepository;

    @Autowired
    private ConsumedEventGuard consumedEventGuard;

    @Test
    @DisplayName("migrations apply and the pending query runs with SKIP LOCKED on real Postgres")
    @Transactional
    void pendingQuery_ShouldRunAgainstMigratedSchema() {
        outboxRepository.save(OutboxEvent.builder()
                .eventKind("CARD_CREATED")
                .payload("{}")
                .build());

        List<OutboxEvent> pending = outboxRepository.findPendingForUpdate(PageRequest.of(0, 10));

        assertThat(pending).isNotEmpty();
    }

    @Test
    @DisplayName("a parked event is excluded from the relay's pending query")
    @Transactional
    void parkedEvent_ShouldNotBePickedUpAgain() {
        OutboxEvent parked = outboxRepository.save(OutboxEvent.builder()
                .eventKind("CARD_CREATED")
                .payload("not json")
                .attempts(10)
                .failedAt(OffsetDateTime.now())
                .lastError("exhausted")
                .build());

        List<OutboxEvent> pending = outboxRepository.findPendingForUpdate(PageRequest.of(0, 10));

        assertThat(pending).extracting(OutboxEvent::getId).doesNotContain(parked.getId());
        assertThat(outboxRepository.countByFailedAtIsNotNull()).isPositive();
    }

    @Test
    @DisplayName("the first claim on an event wins and a redelivery is refused")
    void claim_ShouldBeGrantedOncePerConsumerPerEvent() {
        String eventId = "evt-" + System.nanoTime();

        assertThat(consumedEventGuard.claim("analytics", eventId))
                .as("first delivery must be handled")
                .isTrue();
        assertThat(consumedEventGuard.claim("analytics", eventId))
                .as("a redelivery of the same event must be skipped")
                .isFalse();

        // Each consumer has to handle the event once, so another consumer's claim is independent.
        assertThat(consumedEventGuard.claim("notifications", eventId))
                .as("a different consumer must still get to handle it")
                .isTrue();
    }

    @Test
    @DisplayName("the retention sweep drops claims older than the cutoff")
    @Transactional
    void deleteConsumedBefore_ShouldDropExpiredClaims() {
        String eventId = "evt-" + System.nanoTime();
        assertThat(consumedEventRepository.tryClaim("analytics", eventId))
                .as("the claim must be inserted before the sweep can remove it")
                .isEqualTo(1);

        int deleted = consumedEventRepository.deleteConsumedBefore(OffsetDateTime.now().plusMinutes(1));

        assertThat(deleted).as("a claim older than the cutoff must be swept").isPositive();
    }

    @Test
    @DisplayName("a message with no id is handled rather than dropped")
    void claim_WithoutEventId_ShouldBeGranted() {
        assertThat(consumedEventGuard.claim("analytics", null)).isTrue();
        assertThat(consumedEventGuard.claim("analytics", "  ")).isTrue();
    }
}
