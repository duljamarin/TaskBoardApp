package com.taskboard.model.dto.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Builder;

/**
 * Request object for creating a new list within a board.
 */
@Builder
public record CreateListRequest(

        @NotBlank(message = "List name is required")
        @Size(min = 1, max = 100, message = "List name must be between 1 and 100 characters")
        String name,

        @NotNull(message = "Board ID is required")
        Long boardId,

        @Min(value = 0, message = "Position cannot be negative")
        Integer position
) {
}
