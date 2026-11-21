package com.taskboard.messaging.producer;

import com.taskboard.model.entity.OutboxEvent;
import com.taskboard.model.event.DomainEvent;
import com.taskboard.model.event.DomainEventKind;
import com.taskboard.repository.OutboxEventRepository;
import com.taskboard.service.event.IntegrationEventSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.ObjectMapper;

/**
 * Records integration events in the outbox table.
 *
 * <p>Listens in the BEFORE_COMMIT phase on purpose: the handler still runs inside the originating
 * transaction, so the outbox row commits atomically with the change it describes. An AFTER_COMMIT
 * handler — which is where this used to publish straight to RabbitMQ — runs once the transaction
 * is already durable, so a broker outage there silently dropped the event with nothing left to
 * retry from.
 *
 * <p>If serialization or the insert fails, the exception propagates and the business transaction
 * rolls back. That is deliberate: a change whose event cannot be recorded would leave consumers
 * permanently out of step.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxRecorder {

    private final OutboxEventRepository outboxRepository;
    private final ObjectMapper objectMapper;

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void record(IntegrationEventSource source) {
        DomainEvent event = source.toDomainEvent();
        DomainEventKind kind = DomainEventKind.of(event);

        outboxRepository.save(OutboxEvent.builder()
                .eventKind(kind.name())
                .payload(objectMapper.writeValueAsString(event))
                .build());

        log.debug("Recorded {} in outbox", kind);
    }
}
