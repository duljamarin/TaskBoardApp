package com.taskboard.model.dto.request;

import com.taskboard.model.entity.Priority;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Builder;

import java.time.LocalDate;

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

        @Min(value = 0, message = "Position cannot be negative")
        Integer position,

        Priority priority,

        LocalDate dueDate,

        Long assignedToId
) {

    public CreateCardRequest {
        priority = priority == null ? Priority.MEDIUM : priority;
    }
}
