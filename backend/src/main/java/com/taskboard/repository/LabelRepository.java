package com.taskboard.repository;

import com.taskboard.model.entity.Label;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Repository for Label entity operations.
 */
@Repository
public interface LabelRepository extends JpaRepository<Label, Long> {

    /**
     * Find all labels for a board ordered by name.
     */
    List<Label> findByBoardIdOrderByNameAsc(Long boardId);

    /**
     * Check if a label name already exists in a board.
     */
    boolean existsByBoardIdAndName(Long boardId, String name);

    /**
     * Find label with board eagerly loaded.
     */
    @Query("SELECT l FROM Label l JOIN FETCH l.board WHERE l.id = :id")
    Optional<Label> findByIdWithBoard(@Param("id") Long id);

    /**
     * Lightweight lookup: get the board ID for a label without loading the entity graph.
     * Mirrors {@code ListRepository.findBoardIdByListId} and
     * {@code CardRepository.findBoardIdByCardId}, used by authorization checks.
     */
    @Query("SELECT l.board.id FROM Label l WHERE l.id = :labelId")
    Optional<Long> findBoardIdByLabelId(@Param("labelId") Long labelId);
}

