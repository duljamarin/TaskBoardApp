package com.taskboard.model.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Builder;

/**
 * Request object for creating or updating a label.
 */
@Builder
public record CreateLabelRequest(

        @NotBlank(message = "Label name is required")
        @Size(min = 1, max = 50, message = "Label name must be between 1 and 50 characters")
        String name,

        String color
) {

    /** Applied when the client omits a colour. */
    public static final String DEFAULT_COLOR = "#3498db";

    public CreateLabelRequest {
        color = color == null ? DEFAULT_COLOR : color;
    }
}
