package com.taskboard.model.event;

import lombok.Builder;

import java.time.LocalDateTime;

/**
 * Event published when a new board is created.
 */
@Builder
public record BoardCreatedEvent(
        Long boardId,
        String boardName,
        String description,
        String color,
        Long createdByUserId,
        String createdByUsername,
        LocalDateTime timestamp
) implements DomainEvent {
}
