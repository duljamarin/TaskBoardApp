package com.taskboard.model.event;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * An integration event carried on the RabbitMQ bus.
 *
 * <p>Sealed on purpose: consumers dispatch with an exhaustive {@code switch} over the permitted
 * subtypes, so adding an event type turns every consumer that has not been taught to handle it
 * into a compile error instead of a silently logged warning at runtime.
 *
 * @see com.taskboard.messaging.producer.EventPublisher
 */
public sealed interface DomainEvent extends Serializable
        permits BoardCreatedEvent, CardCreatedEvent, CardMovedEvent, CommentAddedEvent {

    /** The board the event happened on. */
    Long boardId();

    /** When the event was published. */
    LocalDateTime timestamp();
}
