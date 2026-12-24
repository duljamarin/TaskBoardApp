package com.taskboard.model.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.io.Serializable;
import java.time.OffsetDateTime;

/**
 * One integration event awaiting delivery to the message bus.
 *
 * <p>Written in the same transaction as the change it describes, so the event and the change
 * either both exist or neither does.
 */
@Entity
@Table(name = "outbox_events")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OutboxEvent implements Serializable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The {@code DomainEventKind} name, not a class name — see that enum. */
    @Column(name = "event_kind", nullable = false, length = 50)
    private String eventKind;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String payload;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private OffsetDateTime createdAt;

    /** Null while the event is still pending. */
    @Column(name = "published_at")
    private OffsetDateTime publishedAt;

    /**
     * When the relay gave up on this row, after {@code taskboard.outbox.max-attempts} failures.
     *
     * <p>Parked rather than deleted, so a poison event can still be inspected — and so it stops
     * being retried every second forever.
     */
    @Column(name = "failed_at")
    private OffsetDateTime failedAt;

    @Column(nullable = false)
    @Builder.Default
    private int attempts = 0;

    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;
}
