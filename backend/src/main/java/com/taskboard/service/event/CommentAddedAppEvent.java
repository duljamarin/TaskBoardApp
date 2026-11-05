package com.taskboard.service.event;

import com.taskboard.model.dto.response.CommentDTO;
import com.taskboard.model.event.CommentAddedEvent;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * Published after a comment is added (within the transaction).
 * Consumed after commit to send WebSocket + RabbitMQ notifications.
 */
@Builder
public record CommentAddedAppEvent(
        Long commentId,
        Long cardId,
        String cardTitle,
        Long boardId,
        String boardName,
        Long authorId,
        String authorUsername,
        String contentPreview,
        CommentDTO commentDTO
) implements IntegrationEventSource {

    @Override
    public CommentAddedEvent toDomainEvent() {
        return CommentAddedEvent.builder()
                .commentId(commentId)
                .cardId(cardId)
                .cardTitle(cardTitle)
                .boardId(boardId)
                .boardName(boardName)
                .authorId(authorId)
                .authorUsername(authorUsername)
                .contentPreview(contentPreview)
                .timestamp(LocalDateTime.now())
                .build();
    }
}
