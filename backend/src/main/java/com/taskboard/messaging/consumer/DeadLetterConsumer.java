package com.taskboard.messaging.consumer;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Reports messages that exhausted their retries.
 *
 * <p>The dead-letter queue was declared and bound but nothing read it, so a message that failed
 * three times vanished silently. This does not try to recover anything — it makes the loss visible,
 * with enough detail to find the original event.
 */
@Slf4j
@Component
public class DeadLetterConsumer {

    @RabbitListener(queues = "${taskboard.rabbitmq.queue.dead-letter:taskboard.dlq}")
    public void handleDeadLetter(Message message) {
        MessageProperties properties = message.getMessageProperties();

        log.error("Dead-lettered message: eventId={} type={} originalExchange={} originalRoutingKey={} "
                        + "deathCount={} reason={}",
                properties.getMessageId(),
                properties.getHeader("__TypeId__"),
                originalHeader(properties, "exchange"),
                originalRoutingKey(properties),
                originalHeader(properties, "count"),
                originalHeader(properties, "reason"));

        // The body carries card titles and descriptions, so it stays out of the ERROR line that
        // ships to log aggregation; the ids above are enough to find the event. UTF-8 explicitly,
        // because the platform default charset mangles non-ASCII titles on a default-codepage JVM.
        if (log.isDebugEnabled()) {
            log.debug("Dead-lettered message {} body: {}",
                    properties.getMessageId(),
                    new String(message.getBody(), StandardCharsets.UTF_8));
        }
    }

    /**
     * Reads a field from the first {@code x-death} entry, which is the one describing why the
     * broker dead-lettered this message.
     */
    private static Object originalHeader(MessageProperties properties, String field) {
        List<Map<String, ?>> deaths = properties.getHeader("x-death");
        if (deaths == null || deaths.isEmpty()) {
            return null;
        }
        return deaths.getFirst().get(field);
    }

    private static Object originalRoutingKey(MessageProperties properties) {
        Object keys = originalHeader(properties, "routing-keys");
        if (keys instanceof List<?> list && !list.isEmpty()) {
            return list.getFirst();
        }
        return keys;
    }
}
