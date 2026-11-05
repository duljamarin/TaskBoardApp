package com.taskboard.service.event;

import com.taskboard.model.event.BoardCreatedEvent;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * Published after a board is created (within the transaction).
 * Consumed after commit to publish the matching integration event.
 */
@Builder
public record BoardCreatedAppEvent(
        Long boardId,
        String boardName,
        String description,
        String color,
        Long createdByUserId,
        String createdByUsername
) implements IntegrationEventSource {

    @Override
    public BoardCreatedEvent toDomainEvent() {
        return BoardCreatedEvent.builder()
                .boardId(boardId)
                .boardName(boardName)
                .description(description)
                .color(color)
                .createdByUserId(createdByUserId)
                .createdByUsername(createdByUsername)
                .timestamp(LocalDateTime.now())
                .build();
    }
}
