package com.taskboard.model.event;

import com.taskboard.model.entity.Priority;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * Event published when a new card is created.
 */
@Builder
public record CardCreatedEvent(
        Long cardId,
        String cardTitle,
        Long boardId,
        String boardName,
        Long listId,
        String listName,
        Priority priority,
        Long assignedToUserId,
        Long createdByUserId,
        String createdByUsername,
        LocalDateTime dueDate,
        LocalDateTime timestamp
) implements DomainEvent {
}
