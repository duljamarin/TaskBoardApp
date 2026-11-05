package com.taskboard.service.event;

import lombok.Builder;

/**
 * Published after a card is deleted. Drives a WebSocket broadcast only — card deletions are not
 * forwarded to the message bus.
 */
@Builder
public record CardDeletedAppEvent(
        Long boardId,
        Long cardId,
        Long listId
) {
}
