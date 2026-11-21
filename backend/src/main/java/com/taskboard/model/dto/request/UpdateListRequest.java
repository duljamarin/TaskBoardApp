package com.taskboard.model.dto.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Builder;

/**
 * Request object for updating an existing list.
 *
 * <p>No {@code boardId}: a list cannot change boards, and the create request's mandatory
 * {@code boardId} was simply ignored on update.
 */
@Builder
public record UpdateListRequest(

        @NotBlank(message = "List name is required")
        @Size(min = 1, max = 100, message = "List name must be between 1 and 100 characters")
        String name,

        /** Omitted leaves the list where it is. */
        @Min(value = 0, message = "Position cannot be negative")
        Integer position
) {
}
