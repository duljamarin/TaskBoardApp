package com.taskboard.model.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.io.Serializable;
import java.time.OffsetDateTime;
import java.util.Objects;

/**
 * A claim that one consumer has already handled one event.
 *
 * <p>Delivery from the outbox is at-least-once, so a consumer can see the same event twice. Each
 * consumer inserts its claim before doing any work; a primary-key violation means another delivery
 * of the same event already did it.
 *
 * <p>Keyed by consumer name as well as event id, because every consumer must handle each event
 * once — a claim by the notification consumer must not suppress the analytics one.
 */
@Entity
@Table(name = "consumed_events")
@IdClass(ConsumedEvent.Key.class)
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConsumedEvent implements Serializable {

    @Id
    @Column(nullable = false, length = 100)
    private String consumer;

    @Id
    @Column(name = "event_id", nullable = false, length = 100)
    private String eventId;

    @CreationTimestamp
    @Column(name = "consumed_at", updatable = false)
    private OffsetDateTime consumedAt;

    /**
     * Composite primary key. Needs {@code equals}/{@code hashCode} — unlike the other entities
     * here, JPA compares id-class instances by value.
     */
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Key implements Serializable {

        private String consumer;
        private String eventId;

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Key key)) {
                return false;
            }
            return Objects.equals(consumer, key.consumer) && Objects.equals(eventId, key.eventId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(consumer, eventId);
        }
    }
}
