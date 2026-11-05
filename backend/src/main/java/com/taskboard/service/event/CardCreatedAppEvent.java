package com.taskboard.service.event;

import com.taskboard.model.dto.response.CardDTO;
import com.taskboard.model.entity.Priority;
import com.taskboard.model.event.CardCreatedEvent;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * Published after a card is created (within the transaction).
 * Consumed after commit to send WebSocket + RabbitMQ notifications.
 */
@Builder
public record CardCreatedAppEvent(
        Long cardId,
        String cardTitle,
        Long boardId,
        String boardName,
        Long listId,
        String listName,
        Priority priority,
        LocalDateTime dueDate,
        Long assignedToUserId,
        Long createdByUserId,
        String createdByUsername,
        CardDTO cardDTO
) implements IntegrationEventSource {

    @Override
    public CardCreatedEvent toDomainEvent() {
        return CardCreatedEvent.builder()
                .cardId(cardId)
                .cardTitle(cardTitle)
                .boardId(boardId)
                .boardName(boardName)
                .listId(listId)
                .listName(listName)
                .priority(priority)
                .dueDate(dueDate)
                .assignedToUserId(assignedToUserId)
                .createdByUserId(createdByUserId)
                .createdByUsername(createdByUsername)
                .timestamp(LocalDateTime.now())
                .build();
    }
}
