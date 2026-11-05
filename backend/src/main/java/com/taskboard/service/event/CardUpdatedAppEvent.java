package com.taskboard.service.event;

import com.taskboard.model.dto.response.CardDTO;
import lombok.Builder;

/**
 * Published after a card is updated. Drives a WebSocket broadcast only — card edits are not
 * forwarded to the message bus.
 */
@Builder
public record CardUpdatedAppEvent(
        Long boardId,
        CardDTO cardDTO
) {
}
