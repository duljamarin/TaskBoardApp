package com.taskboard.messaging.producer;

import com.taskboard.model.event.DomainEvent;
import com.taskboard.model.event.DomainEventKind;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Sends domain events to RabbitMQ.
 *
 * <p>Each event kind is registered once against its exchange and routing key, so adding an event
 * type means adding a single registry entry rather than another publish method.
 *
 * <p>Publishing waits for the broker's confirm before returning. {@code convertAndSend} on its own
 * only hands the message to the client library, so it succeeds even when the broker never accepts
 * it; the outbox relay needs a real answer before it marks a row delivered.
 *
 * <p>Failures propagate. The relay is the only caller and needs to know, so the row stays pending
 * and is retried — logging and swallowing is what made lost events invisible.
 */
@Slf4j
@Component
public class EventPublisher {

    /** Where an event kind is sent. */
    private record Destination(String exchange, String routingKey) {}

    private final RabbitTemplate rabbitTemplate;
    private final Duration confirmTimeout;

    /** Immutable routing registry, built once at construction. */
    private final Map<DomainEventKind, Destination> routes;

    public EventPublisher(
            RabbitTemplate rabbitTemplate,
            @Value("${taskboard.rabbitmq.confirm-timeout:PT5S}") Duration confirmTimeout,
            @Value("${taskboard.rabbitmq.exchange.card-events}") String cardEventsExchange,
            @Value("${taskboard.rabbitmq.exchange.board-events}") String boardEventsExchange,
            @Value("${taskboard.rabbitmq.routing-key.card-moved}") String cardMovedRoutingKey,
            @Value("${taskboard.rabbitmq.routing-key.card-created}") String cardCreatedRoutingKey,
            @Value("${taskboard.rabbitmq.routing-key.board-created}") String boardCreatedRoutingKey,
            @Value("${taskboard.rabbitmq.routing-key.comment-added}") String commentAddedRoutingKey) {

        this.rabbitTemplate = rabbitTemplate;
        this.confirmTimeout = confirmTimeout;

        Map<DomainEventKind, Destination> destinations = new EnumMap<>(DomainEventKind.class);
        destinations.put(DomainEventKind.CARD_MOVED,
                new Destination(cardEventsExchange, cardMovedRoutingKey));
        destinations.put(DomainEventKind.CARD_CREATED,
                new Destination(cardEventsExchange, cardCreatedRoutingKey));
        destinations.put(DomainEventKind.COMMENT_ADDED,
                new Destination(cardEventsExchange, commentAddedRoutingKey));
        destinations.put(DomainEventKind.BOARD_CREATED,
                new Destination(boardEventsExchange, boardCreatedRoutingKey));
        this.routes = Map.copyOf(destinations);
    }

    /**
     * Publish a domain event to its registered exchange and wait for the broker to confirm it.
     *
     * <p>{@code eventId} is stamped on the message so consumers can recognise a redelivery of the
     * same event. The outbox row id is used for it: delivery is at-least-once, and a republished
     * row must carry the id it carried the first time, so a fresh UUID per attempt would defeat the
     * deduplication entirely.
     *
     * @throws IllegalStateException if the kind has no destination, or the broker rejected the
     *                               message or did not confirm within the timeout
     */
    public void publish(DomainEvent event, String eventId) {
        DomainEventKind kind = DomainEventKind.of(event);
        Destination destination = routes.get(kind);
        if (destination == null) {
            throw new IllegalStateException("No RabbitMQ destination registered for " + kind);
        }

        log.debug("Publishing {}: exchange={} routingKey={} eventId={}",
                kind, destination.exchange(), destination.routingKey(), eventId);

        CorrelationData correlation = new CorrelationData(UUID.randomUUID().toString());
        rabbitTemplate.convertAndSend(
                destination.exchange(), destination.routingKey(), event,
                message -> {
                    message.getMessageProperties().setMessageId(eventId);
                    return message;
                },
                correlation);
        awaitConfirm(kind, correlation);
    }

    private void awaitConfirm(DomainEventKind kind, CorrelationData correlation) {
        CorrelationData.Confirm confirm;
        try {
            confirm = correlation.getFuture()
                    .get(confirmTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted awaiting broker confirm for " + kind, e);
        } catch (Exception e) {
            throw new IllegalStateException("No broker confirm for " + kind + " within "
                    + confirmTimeout, e);
        }

        if (!confirm.ack()) {
            throw new IllegalStateException(
                    "Broker rejected " + kind + ": " + confirm.reason());
        }
        if (correlation.getReturned() != null) {
            // Acked but unroutable: no queue is bound to the routing key.
            throw new IllegalStateException("Event " + kind + " was unroutable: "
                    + correlation.getReturned().getReplyText());
        }
    }
}
