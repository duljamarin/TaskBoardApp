package com.taskboard.messaging.consumer;

import com.taskboard.repository.ConsumedEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Makes an at-least-once event delivery safe to handle exactly once.
 *
 * <p>Outbox delivery can repeat an event (a crash between the broker accepting a message and the
 * row being marked republishes it), and Rabbit's own retry can too. Without a guard, a replayed
 * {@code CardCreatedEvent} inserted a second notification row, and a replayed {@code CardMovedEvent}
 * double-counted the analytics metric, because Redis {@code INCR} is not idempotent.
 *
 * <p>The claim is inserted in its own transaction, so winning it does not depend on whatever the
 * caller does next, and a loser can be recognised immediately rather than at the caller's commit.
 * This does mean a consumer that wins the claim and then fails will not retry — the event is
 * recorded as handled. That is the right trade for notifications and counters, where a duplicate is
 * worse than a miss; work that must not be dropped belongs in the outbox instead.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConsumedEventGuard {

    private final ConsumedEventRepository consumedEventRepository;

    /**
     * Try to claim an event for a consumer.
     *
     * @param consumer stable name of the consuming component
     * @param eventId  the message id stamped by {@code EventPublisher} — the outbox row id
     * @return {@code true} if this caller should handle the event, {@code false} if another
     *         delivery already has. An absent {@code eventId} returns {@code true}: a message with
     *         no id cannot be deduplicated, and dropping it would be worse than handling it twice.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean claim(String consumer, String eventId) {
        if (eventId == null || eventId.isBlank()) {
            log.warn("Event for {} carries no message id; handling without deduplication", consumer);
            return true;
        }

        if (consumedEventRepository.tryClaim(consumer, eventId) == 0) {
            log.info("Skipping duplicate delivery of event {} to {}", eventId, consumer);
            return false;
        }
        return true;
    }
}
