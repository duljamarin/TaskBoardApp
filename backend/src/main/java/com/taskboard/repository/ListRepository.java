package com.taskboard.repository;

import com.taskboard.model.entity.BoardList;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Repository for BoardList entity operations.
 */
@Repository
public interface ListRepository extends JpaRepository<BoardList, Long> {

    /**
     * Find all lists for a board ordered by position.
     */
    List<BoardList> findByBoardIdOrderByPositionAsc(Long boardId);

    /**
     * Find a list with its cards.
     */
    @Query("SELECT l FROM BoardList l LEFT JOIN FETCH l.cards WHERE l.id = :id")
    Optional<BoardList> findByIdWithCards(@Param("id") Long id);

    /**
     * Lock a list row for update to serialize concurrent position changes.
     * Use this before any operation that reads and then modifies card positions
     * within this list, to prevent lost-update race conditions under READ COMMITTED.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "5000"))
    @Query("SELECT l FROM BoardList l WHERE l.id = :id")
    Optional<BoardList> findByIdForUpdate(@Param("id") Long id);

    /**
     * Update positions of lists at or after a given position.
     *
     * <p>{@code clearAutomatically} so entities loaded earlier in this transaction do not flush
     * their stale positions back over this update; {@code flushAutomatically} so pending inserts
     * land before the renumbering.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE BoardList l SET l.position = l.position + 1 " +
           "WHERE l.board.id = :boardId AND l.position >= :position")
    void incrementPositionsFrom(@Param("boardId") Long boardId, @Param("position") Integer position);

    /**
     * Update positions of lists after deletion. See {@link #incrementPositionsFrom}.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE BoardList l SET l.position = l.position - 1 " +
           "WHERE l.board.id = :boardId AND l.position > :position")
    void decrementPositionsAfter(@Param("boardId") Long boardId, @Param("position") Integer position);

    /**
     * Shift a run of lists down by one, used when a list moves to a later position.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE BoardList l SET l.position = l.position - 1 " +
           "WHERE l.board.id = :boardId AND l.position > :fromPosition AND l.position <= :toPosition")
    void shiftDownBetween(@Param("boardId") Long boardId,
                          @Param("fromPosition") Integer fromPosition,
                          @Param("toPosition") Integer toPosition);

    /**
     * Shift a run of lists up by one, used when a list moves to an earlier position.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE BoardList l SET l.position = l.position + 1 " +
           "WHERE l.board.id = :boardId AND l.position >= :toPosition AND l.position < :fromPosition")
    void shiftUpBetween(@Param("boardId") Long boardId,
                        @Param("fromPosition") Integer fromPosition,
                        @Param("toPosition") Integer toPosition);

    /**
     * Count lists in a board.
     */
    long countByBoardId(Long boardId);

    /**
     * Lightweight lookup: get the board ID for a list without loading the full entity.
     */
    @Query("SELECT l.board.id FROM BoardList l WHERE l.id = :listId")
    Optional<Long> findBoardIdByListId(@Param("listId") Long listId);
}
