package com.taskboard.model.dto.request;

import com.taskboard.model.entity.Priority;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * Request object for creating a new card.
 */
@Builder
public record CreateCardRequest(

        @NotBlank(message = "Card title is required")
        @Size(min = 1, max = 255, message = "Card title must be between 1 and 255 characters")
        String title,

        @Size(max = 5000, message = "Description cannot exceed 5000 characters")
        String description,

        @NotNull(message = "List ID is required")
        Long listId,

        Integer position,

        Priority priority,

        /*
         * Due date for the card, as a date-only string from the frontend ("yyyy-MM-dd").
         * Converted to a {@link LocalDateTime} by {@link #dueDateAsLocalDateTime()}.
         */
        String dueDate,

        Long assignedToId
) {

    public CreateCardRequest {
        priority = priority == null ? Priority.MEDIUM : priority;
    }

    /**
     * The due date as a {@link LocalDateTime}, or {@code null} when none was supplied.
     */
    public LocalDateTime dueDateAsLocalDateTime() {
        return DueDates.parse(dueDate);
    }
}
