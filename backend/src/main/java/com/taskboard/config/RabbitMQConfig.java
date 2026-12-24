package com.taskboard.config;

import org.springframework.amqp.core.*;
import org.springframework.amqp.support.converter.JacksonJavaTypeMapper;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ configuration for event-driven messaging.
 * Defines exchanges, queues, and bindings for card and board events.
 */
@Configuration
public class RabbitMQConfig {

    @Value("${taskboard.rabbitmq.exchange.card-events:taskboard.card.events}")
    private String cardEventsExchange;

    @Value("${taskboard.rabbitmq.exchange.board-events:taskboard.board.events}")
    private String boardEventsExchange;

    @Value("${taskboard.rabbitmq.queue.notifications:taskboard.notifications}")
    private String notificationsQueue;

    @Value("${taskboard.rabbitmq.queue.analytics:taskboard.analytics}")
    private String analyticsQueue;

    // Routing keys are read from the same properties EventPublisher publishes with. Hardcoding
    // them here meant a change to taskboard.rabbitmq.routing-key.* would publish to a key nothing
    // was bound to, and EventPublisher would then reject the event as unroutable.
    @Value("${taskboard.rabbitmq.routing-key.card-moved:card.moved}")
    private String cardMovedRoutingKey;

    @Value("${taskboard.rabbitmq.routing-key.card-created:card.created}")
    private String cardCreatedRoutingKey;

    @Value("${taskboard.rabbitmq.routing-key.board-created:board.created}")
    private String boardCreatedRoutingKey;

    @Value("${taskboard.rabbitmq.routing-key.comment-added:comment.added}")
    private String commentAddedRoutingKey;

    @Value("${taskboard.rabbitmq.exchange.dead-letter:taskboard.dlx}")
    private String deadLetterExchange;

    @Value("${taskboard.rabbitmq.queue.dead-letter:taskboard.dlq}")
    private String deadLetterQueue;

    @Value("${taskboard.rabbitmq.routing-key.dead-letter:dlq}")
    private String deadLetterRoutingKey;

    // Exchanges
    @Bean
    public DirectExchange cardEventsExchange() {
        return new DirectExchange(cardEventsExchange, true, false);
    }

    @Bean
    public DirectExchange boardEventsExchange() {
        return new DirectExchange(boardEventsExchange, true, false);
    }

    @Bean
    public DirectExchange deadLetterExchange() {
        return new DirectExchange(deadLetterExchange, true, false);
    }

    // Queues
    @Bean
    public Queue notificationsQueue() {
        return QueueBuilder.durable(notificationsQueue)
                .withArgument("x-dead-letter-exchange", deadLetterExchange)
                .withArgument("x-dead-letter-routing-key", deadLetterRoutingKey)
                .build();
    }

    @Bean
    public Queue analyticsQueue() {
        return QueueBuilder.durable(analyticsQueue)
                .withArgument("x-dead-letter-exchange", deadLetterExchange)
                .withArgument("x-dead-letter-routing-key", deadLetterRoutingKey)
                .build();
    }

    @Bean
    public Queue deadLetterQueue() {
        return QueueBuilder.durable(deadLetterQueue).build();
    }

    // Bindings for card events
    @Bean
    public Binding notificationsCardMovedBinding(Queue notificationsQueue, DirectExchange cardEventsExchange) {
        return BindingBuilder.bind(notificationsQueue)
                .to(cardEventsExchange)
                .with(cardMovedRoutingKey);
    }

    @Bean
    public Binding notificationsCardCreatedBinding(Queue notificationsQueue, DirectExchange cardEventsExchange) {
        return BindingBuilder.bind(notificationsQueue)
                .to(cardEventsExchange)
                .with(cardCreatedRoutingKey);
    }

    @Bean
    public Binding analyticsCardMovedBinding(Queue analyticsQueue, DirectExchange cardEventsExchange) {
        return BindingBuilder.bind(analyticsQueue)
                .to(cardEventsExchange)
                .with(cardMovedRoutingKey);
    }

    @Bean
    public Binding analyticsCardCreatedBinding(Queue analyticsQueue, DirectExchange cardEventsExchange) {
        return BindingBuilder.bind(analyticsQueue)
                .to(cardEventsExchange)
                .with(cardCreatedRoutingKey);
    }

    // Bindings for board events
    @Bean
    public Binding notificationsBoardCreatedBinding(Queue notificationsQueue, DirectExchange boardEventsExchange) {
        return BindingBuilder.bind(notificationsQueue)
                .to(boardEventsExchange)
                .with(boardCreatedRoutingKey);
    }

    @Bean
    public Binding analyticsBoardCreatedBinding(Queue analyticsQueue, DirectExchange boardEventsExchange) {
        return BindingBuilder.bind(analyticsQueue)
                .to(boardEventsExchange)
                .with(boardCreatedRoutingKey);
    }

    // Bindings for comment events
    // Comments route to notifications only — they are not an analytics workflow metric.
    @Bean
    public Binding notificationsCommentAddedBinding(Queue notificationsQueue, DirectExchange cardEventsExchange) {
        return BindingBuilder.bind(notificationsQueue)
                .to(cardEventsExchange)
                .with(commentAddedRoutingKey);
    }

    // Dead letter binding
    @Bean
    public Binding deadLetterBinding(Queue deadLetterQueue, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(deadLetterQueue)
                .to(deadLetterExchange)
                .with(deadLetterRoutingKey);
    }

    /**
     * Configure JSON message converter with Jackson 3.
     * Uses JacksonJsonMessageConverter (Spring AMQP 4.0+).
     * Configures trusted packages to allow deserialization of event classes.
     */
    @Bean
    public MessageConverter messageConverter() {
        JacksonJsonMessageConverter converter =
                new JacksonJsonMessageConverter("com.taskboard.model.event", "com.taskboard.*", "java.util", "java.time");
        // Ensure __TypeId__ header drives deserialization (critical for Object-typed listener methods)
        converter.setTypePrecedence(JacksonJavaTypeMapper.TypePrecedence.TYPE_ID);
        return converter;
    }
}

