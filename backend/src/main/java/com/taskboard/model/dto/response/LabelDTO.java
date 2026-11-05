package com.taskboard.model.dto.response;

import com.taskboard.model.entity.Label;
import lombok.Builder;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * Data Transfer Object for Label entity.
 */
@Builder
public record LabelDTO(
        Long id,
        String name,
        String color,
        Long boardId,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) implements Serializable {

    /**
     * Convert a Label entity to a LabelDTO. Reads the lazy {@code board} association for its id.
     */
    public static LabelDTO from(Label label) {
        return LabelDTO.builder()
                .id(label.getId())
                .name(label.getName())
                .color(label.getColor())
                .boardId(label.getBoard().getId())
                .createdAt(label.getCreatedAt())
                .updatedAt(label.getUpdatedAt())
                .build();
    }
}
