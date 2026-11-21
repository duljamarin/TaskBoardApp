package com.taskboard.model.dto.request;

import com.taskboard.model.entity.Priority;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Builder;

import java.time.LocalDate;

/**
 * Request object for updating an existing card. The card keeps its current list and position —
 * use the move endpoint to relocate it.
 *
 * <p>PUT replaces the card's editable fields: every field here is applied as given, so omitting
 * {@code assignedToId} or {@code dueDate} clears it rather than leaving the previous value in
 * place. Previously {@code assignedToId == null} meant "keep" while {@code dueDate == null} meant
 * "clear", which left no way to unassign a card at all.
 */
@Builder
public record UpdateCardRequest(

        @NotBlank(message = "Card title is required")
        @Size(min = 1, max = 255, message = "Card title must be between 1 and 255 characters")
        String title,

        @Size(max = 5000, message = "Description cannot exceed 5000 characters")
        String description,

        Priority priority,

        LocalDate dueDate,

        Long assignedToId
) {

    public UpdateCardRequest {
        priority = priority == null ? Priority.MEDIUM : priority;
    }
}
