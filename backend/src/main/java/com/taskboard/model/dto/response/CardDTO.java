package com.taskboard.model.dto.response;

import com.taskboard.model.entity.Card;
import com.taskboard.model.entity.Priority;
import lombok.Builder;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Data Transfer Object for Card entity.
 */
@Builder
public record CardDTO(
        Long id,
        String title,
        String description,
        Long boardId,
        Long listId,
        String listName,
        Integer position,
        Long assignedToId,
        String assignedToUsername,
        String assignedToFullName,
        Priority priority,
        LocalDateTime dueDate,
        List<LabelDTO> labels,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) implements Serializable {

    public CardDTO {
        labels = labels == null ? List.of() : List.copyOf(labels);
    }

    /**
     * Convert a Card entity to a CardDTO.
     *
     * <p>Reads {@code card.getList()}, {@code card.getAssignedTo()} and {@code card.getLabels()},
     * all of which are lazy. Load the card through {@code CardRepository.findByIdWithDetails} (or
     * an equivalent {@code JOIN FETCH}) so this does not trigger extra selects per card.
     */
    public static CardDTO from(Card card) {
        return CardDTO.builder()
                .id(card.getId())
                .title(card.getTitle())
                .description(card.getDescription())
                .boardId(card.getBoard() != null ? card.getBoard().getId() : null)
                .listId(card.getList().getId())
                .listName(card.getList().getName())
                .position(card.getPosition())
                .assignedToId(card.getAssignedTo() != null ? card.getAssignedTo().getId() : null)
                .assignedToUsername(card.getAssignedTo() != null ? card.getAssignedTo().getUsername() : null)
                .assignedToFullName(card.getAssignedTo() != null ? card.getAssignedTo().getFullName() : null)
                .priority(card.getPriority())
                .dueDate(card.getDueDate())
                .labels(card.getLabels() != null
                        ? card.getLabels().stream().map(LabelDTO::from).toList()
                        : List.of())
                .createdAt(card.getCreatedAt())
                .updatedAt(card.getUpdatedAt())
                .build();
    }
}
