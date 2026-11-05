package com.taskboard.model.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request DTO for creating or editing a comment.
 * Shared for both POST (create) and PUT (edit) operations.
 */
public record CreateCommentRequest(

        @NotBlank(message = "Comment content is required")
        @Size(max = 5000, message = "Comment cannot exceed 5000 characters")
        String content
) {
}
