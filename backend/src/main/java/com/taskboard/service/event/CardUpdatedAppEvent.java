package com.taskboard.service.event;

import com.taskboard.model.dto.response.CardDTO;
import lombok.Builder;

/**
 * Published after a card is updated.
 *
 * <p>Always drives a WebSocket broadcast. It reaches the message bus only when the assignee
 * actually changed ({@link #assigneeChanged()}), so a new assignee is notified without sending a
 * notification for every title or description edit.
 */
@Builder
public record CardUpdatedAppEvent(
        Long boardId,
        String boardName,
        Long cardId,
        String cardTitle,
        Long assignedToUserId,
        boolean assigneeChanged,
        Long updatedByUserId,
        CardDTO cardDTO
) {
}
