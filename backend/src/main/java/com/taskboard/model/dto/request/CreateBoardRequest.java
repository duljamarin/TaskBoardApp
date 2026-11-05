package com.taskboard.model.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Builder;

/**
 * Request object for creating a new board.
 */
@Builder
public record CreateBoardRequest(

        @NotBlank(message = "Board name is required")
        @Size(min = 1, max = 100, message = "Board name must be between 1 and 100 characters")
        String name,

        @Size(max = 1000, message = "Description cannot exceed 1000 characters")
        String description,

        String color,

        Long ownerId
) {

    /** Applied when the client omits a colour. */
    public static final String DEFAULT_COLOR = "#3498db";

    public CreateBoardRequest {
        color = color == null ? DEFAULT_COLOR : color;
    }
}
