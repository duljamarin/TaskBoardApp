package com.taskboard.model.event;

import lombok.Builder;

import java.time.LocalDateTime;

/**
 * Event published when a card is moved between lists or positions.
 */
@Builder
public record CardMovedEvent(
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
        LocalDateTime timestamp
) implements DomainEvent {
}
