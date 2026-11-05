package com.taskboard.model.dto.request;

import com.taskboard.model.entity.Priority;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * Request object for updating an existing card.
 * Unlike {@link CreateCardRequest}, listId is not required (the card stays in its current list).
 */
@Builder
public record UpdateCardRequest(

        @NotBlank(message = "Card title is required")
        @Size(min = 1, max = 255, message = "Card title must be between 1 and 255 characters")
        String title,

        @Size(max = 5000, message = "Description cannot exceed 5000 characters")
        String description,

        Priority priority,

        String dueDate,

        Long assignedToId
) {

    /**
     * The due date as a {@link LocalDateTime}, or {@code null} when none was supplied.
     */
    public LocalDateTime dueDateAsLocalDateTime() {
        return DueDates.parse(dueDate);
    }
}
