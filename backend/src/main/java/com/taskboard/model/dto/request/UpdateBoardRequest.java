package com.taskboard.model.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Builder;

/**
 * Request object for updating an existing board.
 *
 * <p>Deliberately has no {@code ownerId}: updating a board needs EDITOR rights, and accepting an
 * owner here let an editor hand the board to themselves — or, with an unknown id, leave it with no
 * owner at all. Ownership changes belong to a separate owner-only operation.
 */
@Builder
public record UpdateBoardRequest(

        @NotBlank(message = "Board name is required")
        @Size(min = 1, max = 100, message = "Board name must be between 1 and 100 characters")
        String name,

        @Size(max = 1000, message = "Description cannot exceed 1000 characters")
        String description,

        String color
) {
}
