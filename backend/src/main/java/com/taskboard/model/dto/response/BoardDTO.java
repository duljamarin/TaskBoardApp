package com.taskboard.model.dto.response;

import com.taskboard.model.entity.Board;
import lombok.Builder;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Data Transfer Object for Board entity.
 */
@Builder
public record BoardDTO(
        Long id,
        String name,
        String description,
        String color,
        Long ownerId,
        String ownerUsername,
        Boolean archived,
        List<ListDTO> lists,
        List<BoardMemberDTO> members,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) implements Serializable {

    public BoardDTO {
        lists = lists == null ? List.of() : List.copyOf(lists);
        members = members == null ? List.of() : List.copyOf(members);
    }

    /**
     * Convert without touching the lazily loaded {@code lists} collection.
     *
     * <p>Use this when the board's lists were not fetched — for a board that was just created or
     * updated, for instance. Reading {@code board.getLists()} there would fire an extra query
     * inside the transaction, or throw {@code LazyInitializationException} outside it
     * ({@code spring.jpa.open-in-view} is off).
     */
    public static BoardDTO from(Board board) {
        return from(board, List.of());
    }

    /**
     * Convert including lists and their cards.
     *
     * <p>Requires {@code lists}, each list's {@code cards}, and each card's {@code labels} to be
     * initialised already — load the board through one of the {@code JOIN FETCH} queries on
     * {@code BoardRepository} first, or this walks the graph lazily and triggers N+1 selects.
     */
    public static BoardDTO fromWithDetails(Board board) {
        return from(board, board.getLists().stream()
                .map(ListDTO::fromWithCards)
                .toList());
    }

    private static BoardDTO from(Board board, List<ListDTO> lists) {
        return BoardDTO.builder()
                .id(board.getId())
                .name(board.getName())
                .description(board.getDescription())
                .color(board.getColor())
                .ownerId(board.getOwner() != null ? board.getOwner().getId() : null)
                .ownerUsername(board.getOwner() != null ? board.getOwner().getUsername() : null)
                .archived(board.getArchived())
                .lists(lists)
                .createdAt(board.getCreatedAt())
                .updatedAt(board.getUpdatedAt())
                .build();
    }
}
