package com.taskboard.model.event;

import lombok.Builder;

import java.time.LocalDateTime;

/**
 * Event published to RabbitMQ when a comment is added to a card.
 * Consumed by NotificationConsumer to notify relevant users.
 *
 * @param contentPreview first 100 characters of the comment, for notification previews
 */
@Builder
public record CommentAddedEvent(
        Long commentId,
        Long cardId,
        String cardTitle,
        Long boardId,
        String boardName,
        Long authorId,
        String authorUsername,
        String contentPreview,
        LocalDateTime timestamp
) implements DomainEvent {
}
