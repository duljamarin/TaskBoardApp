package com.taskboard.service.event;

import com.taskboard.model.event.DomainEvent;

/**
 * An in-process application event that also has to be forwarded to the message bus.
 *
 * <p>Each implementation knows how to translate itself into the integration event RabbitMQ
 * carries, so {@link BoardEventListener} forwards without restating the mapping field by field.
 * Application events that only drive a WebSocket broadcast (such as
 * {@link CardUpdatedAppEvent}) deliberately do not implement this.
 */
public interface IntegrationEventSource {

    /** The integration event to publish on the bus. */
    DomainEvent toDomainEvent();
}
