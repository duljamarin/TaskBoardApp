package com.taskboard.service.event;

import com.taskboard.model.dto.response.CardDTO;
import com.taskboard.model.event.CardMovedEvent;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * Published after a card is moved (within the transaction).
 * Consumed after commit to send WebSocket + RabbitMQ notifications.
 */
@Builder
public record CardMovedAppEvent(
        Long cardId,
        String cardTitle,
        Long boardId,
        String boardName,
        Long fromListId,
        String fromListName,
        Integer fromPosition,
        Long toListId,
        String toListName,
        Integer toPosition,
        Long movedByUserId,
        String movedByUsername,
        CardDTO cardDTO
) implements IntegrationEventSource {

    @Override
    public CardMovedEvent toDomainEvent() {
        return CardMovedEvent.builder()
                .cardId(cardId)
                .cardTitle(cardTitle)
                .boardId(boardId)
                .boardName(boardName)
                .fromListId(fromListId)
                .fromListName(fromListName)
                .fromPosition(fromPosition)
                .toListId(toListId)
                .toListName(toListName)
                .toPosition(toPosition)
                .movedByUserId(movedByUserId)
                .movedByUsername(movedByUsername)
                .timestamp(LocalDateTime.now())
                .build();
    }
}
