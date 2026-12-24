package com.taskboard.repository;

import com.taskboard.model.entity.ConsumedEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;

@Repository
public interface ConsumedEventRepository
        extends JpaRepository<ConsumedEvent, ConsumedEvent.Key> {

    /**
     * Claim an event for a consumer, or do nothing if this consumer already claimed it.
     *
     * <p>A plain {@code save} cannot express this. {@code ConsumedEvent} has an {@code @IdClass}
     * with assigned ids, so Spring Data sees a non-null id, treats the entity as not new and routes
     * it through {@code merge} — a SELECT followed by an INSERT or an UPDATE. That never violates
     * the primary key, so the duplicate detection the guard relies on silently never fired.
     *
     * <p>{@code ON CONFLICT DO NOTHING} settles it in one statement instead, with no reliance on an
     * exception for control flow and no window between checking and inserting. {@code consumed_at}
     * is left to its {@code DEFAULT NOW()}.
     *
     * @return 1 if this caller won the claim, 0 if it was already held
     */
    @Modifying
    @Query(value = "INSERT INTO consumed_events (consumer, event_id) "
                   + "VALUES (:consumer, :eventId) ON CONFLICT DO NOTHING",
           nativeQuery = true)
    int tryClaim(@Param("consumer") String consumer, @Param("eventId") String eventId);

    /**
     * Drop claims older than the cutoff so the table does not grow without bound.
     *
     * <p>Safe because the outbox stops retrying a row long before this: a claim only has to outlive
     * the window in which a redelivery of the same event is possible.
     */
    @Modifying
    @Query("DELETE FROM ConsumedEvent c WHERE c.consumedAt < :cutoff")
    int deleteConsumedBefore(@Param("cutoff") OffsetDateTime cutoff);
}
