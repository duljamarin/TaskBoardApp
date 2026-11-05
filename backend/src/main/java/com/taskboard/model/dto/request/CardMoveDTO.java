package com.taskboard.model.dto.request;

import jakarta.validation.constraints.NotNull;

/**
 * DTO for moving a card to a different list or position.
 */
public record CardMoveDTO(

        @NotNull(message = "New list ID is required")
        Long newListId,

        @NotNull(message = "New position is required")
        Integer newPosition
) {
}
