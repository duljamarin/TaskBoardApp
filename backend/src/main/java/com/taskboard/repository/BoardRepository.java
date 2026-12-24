package com.taskboard.repository;

import com.taskboard.model.entity.Board;
import com.taskboard.model.entity.BoardList;
import com.taskboard.model.entity.Card;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/**
 * Repository for Board entity operations.
 */
@Repository
public interface BoardRepository extends JpaRepository<Board, Long> {

    /**
     * Find all non-archived boards with lists and owner eagerly loaded.
     *
     * <p>The owner is fetched because {@code BoardDTO} reads {@code owner.getUsername()}; left
     * outside the query it costs a select per distinct owner. It is a to-one next to the single
     * {@code b.lists} collection, so it adds no rows — the owner columns simply repeat across the
     * list rows the query already returns. {@code LEFT} because {@code owner_id} is nullable.
     */
    @Query("SELECT DISTINCT b FROM Board b " +
           "LEFT JOIN FETCH b.lists " +
           "LEFT JOIN FETCH b.owner " +
           "WHERE b.archived = false " +
           "ORDER BY b.id DESC")
    List<Board> findAllByArchivedFalseWithLists();

    /**
     * Find non-archived boards where the user is a member, with lists and owner eagerly loaded.
     */
    @Query("SELECT DISTINCT b FROM Board b " +
           "LEFT JOIN FETCH b.lists " +
           "LEFT JOIN FETCH b.owner " +
           "JOIN BoardMember bm ON bm.board = b " +
           "WHERE bm.user.id = :userId AND b.archived = false " +
           "ORDER BY b.id DESC")
    List<Board> findByMemberUserIdAndArchivedFalseWithLists(@Param("userId") Long userId);

    /**
     * Find a specific non-archived board by ID.
     */
    Optional<Board> findByIdAndArchivedFalse(Long id);
     /** Find board with all lists and the owner eagerly loaded (first step).
     * We cannot fetch multiple bags in one query, so we split it into two queries.
     */
    @Query("SELECT DISTINCT b FROM Board b " +
           "LEFT JOIN FETCH b.lists " +
           "LEFT JOIN FETCH b.owner " +
           "WHERE b.id = :id AND b.archived = false")
    Optional<Board> findByIdWithListsAndCards(Long id);

    /**
     * Fetch cards for all lists of a specific board (second step).
     */
    @Query("SELECT DISTINCT l FROM BoardList l " +
           "LEFT JOIN FETCH l.cards " +
           "WHERE l.board.id = :boardId " +
           "ORDER BY l.position ASC")
    List<BoardList> findListsWithCardsByBoardId(@Param("boardId") Long boardId);

    /**
     * Batch-fetch cards for all lists across multiple boards in a single query.
     * Used by getAllBoards to avoid N+1 (one query per board).
     */
    @Query("SELECT DISTINCT l FROM BoardList l " +
           "LEFT JOIN FETCH l.cards " +
           "WHERE l.board.id IN :boardIds " +
           "ORDER BY l.position ASC")
    List<BoardList> findListsWithCardsByBoardIds(@Param("boardIds") List<Long> boardIds);

    /**
     * Fetch cards with their labels and assignees across several boards (third step).
     *
     * <p>Both are read by {@code CardDTO.from} during DTO conversion; without this they cost a
     * select per batch of cards for labels and another per batch of distinct assignees.
     * {@code c.assignedTo} is a to-one and {@code c.labels} a {@code Set}, so the pair is safe to
     * fetch together — only two collections in one query would produce a cartesian product.
     *
     * <p>Called for its effect on the persistence context; the returned list is discarded.
     */
    @Query("SELECT DISTINCT c FROM Card c " +
           "LEFT JOIN FETCH c.assignedTo " +
           "LEFT JOIN FETCH c.labels " +
           "WHERE c.list.board.id IN :boardIds")
    List<Card> findCardsWithLabelsAndAssigneesByBoardIds(@Param("boardIds") List<Long> boardIds);

    /**
     * Lock a board row for update to serialize concurrent list position changes.
     * Use this before any operation that reads and then modifies list positions
     * within this board, to prevent lost-update race conditions under READ COMMITTED.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Board b WHERE b.id = :id")
    Optional<Board> findByIdForUpdate(Long id);

    /**
     * Lightweight ownership check — returns only the owner's user ID.
     * Avoids loading the full Board entity graph for authorization checks.
     */
    @Query("SELECT b.owner.id FROM Board b WHERE b.id = :boardId")
    Optional<Long> findOwnerIdByBoardId(@Param("boardId") Long boardId);
}

