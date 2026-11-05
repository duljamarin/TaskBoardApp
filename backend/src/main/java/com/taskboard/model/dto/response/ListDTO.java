package com.taskboard.model.dto.response;

import com.taskboard.model.entity.BoardList;
import lombok.Builder;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Data Transfer Object for BoardList entity.
 */
@Builder
public record ListDTO(
        Long id,
        String name,
        Long boardId,
        Integer position,
        List<CardDTO> cards,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) implements Serializable {

    public ListDTO {
        cards = cards == null ? List.of() : List.copyOf(cards);
    }

    /**
     * Convert without touching the lazily loaded {@code cards} collection.
     *
     * <p>Use this when the list's cards were not fetched; reading {@code list.getCards()} there
     * costs an extra query inside the transaction and throws outside it.
     */
    public static ListDTO from(BoardList list) {
        return from(list, List.of());
    }

    /**
     * Convert including the list's cards. Requires the {@code cards} collection to be initialised
     * already — see {@code ListRepository.findByIdWithCards}.
     */
    public static ListDTO fromWithCards(BoardList list) {
        return from(list, list.getCards().stream()
                .map(CardDTO::from)
                .toList());
    }

    private static ListDTO from(BoardList list, List<CardDTO> cards) {
        return ListDTO.builder()
                .id(list.getId())
                .name(list.getName())
                .boardId(list.getBoard().getId())
                .position(list.getPosition())
                .cards(cards)
                .createdAt(list.getCreatedAt())
                .updatedAt(list.getUpdatedAt())
                .build();
    }
}
