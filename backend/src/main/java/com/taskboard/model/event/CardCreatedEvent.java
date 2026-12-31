package com.taskboard.model.event;

import com.taskboard.model.entity.Priority;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * Event published when a new card is created.
 */
@Builder
public record CardCreatedEvent(
        Long cardId,
        String cardTitle,
        Long boardId,
        String boardName,
        Long listId,
        String listName,
        Priority priority,
        Long assignedToUserId,
        Long createdByUserId,
        String createdByUsername,
        LocalDateTime dueDate,
        LocalDateTime timestamp
) implements DomainEvent {

    /**
     * Mirrors {@code CreateCardRequest}, which defaults the same field, so a card created without an
     * explicit priority does not produce an event whose priority is null.
     *
     * <p>This matters beyond tidiness: {@code AnalyticsConsumer} dereferences {@code priority()} to
     * build the {@code cards_created_priority_*} metric name, and the consumer runs after
     * {@code ConsumedEventGuard} has already claimed the event in its own transaction. A null here
     * therefore threw *after* the event was recorded as handled, so it was never redelivered and the
     * priority and per-user counters were lost for good while the aggregate totals stayed applied.
     * Both the builder and Jackson route through this constructor, so an outbox payload
     * deserialized without a priority is normalised too.
     */
    public CardCreatedEvent {
        priority = priority == null ? Priority.MEDIUM : priority;
    }
}
