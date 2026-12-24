package com.taskboard.repository;

import com.taskboard.model.entity.Card;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Repository for Card entity operations.
 */
@Repository
public interface CardRepository extends JpaRepository<Card, Long> {

    /**
     * Find all cards in a list ordered by position, with everything {@code CardDTO.from} reads.
     *
     * <p>Without the fetches each card costs extra selects for its list, board, assignee and
     * labels during DTO conversion.
     */
    @Query("SELECT DISTINCT c FROM Card c " +
           "JOIN FETCH c.list l " +
           "JOIN FETCH l.board " +
           "LEFT JOIN FETCH c.assignedTo " +
           "LEFT JOIN FETCH c.labels " +
           "WHERE l.id = :listId " +
           "ORDER BY c.position ASC")
    List<Card> findByListIdWithDetails(@Param("listId") Long listId);

    /**
     * Find card with list, board, assignee and labels info.
     */
    @Query("SELECT c FROM Card c " +
           "LEFT JOIN FETCH c.list l " +
           "LEFT JOIN FETCH l.board " +
           "LEFT JOIN FETCH c.assignedTo " +
           "LEFT JOIN FETCH c.labels " +
           "WHERE c.id = :id")
    Optional<Card> findByIdWithDetails(@Param("id") Long id);

    /**
     * How many cards a list holds — the position a card appended to the end takes.
     */
    long countByListId(Long listId);

    /**
     * A card's current slot — which list it is in and where — read as scalars.
     *
     * <p>Deliberately a projection rather than an entity read. Re-reading the entity inside the
     * same transaction returns the instance already in the persistence context, still carrying the
     * position this transaction read before it blocked on the list locks; even a pessimistic-lock
     * query returns that managed instance rather than refreshing it. A scalar query is not served
     * from the persistence context, so this is the committed state.
     */
    @Query("SELECT c.list.id AS listId, c.list.name AS listName, "
           + "c.list.board.id AS boardId, c.position AS position "
           + "FROM Card c WHERE c.id = :id")
    Optional<CardSlotProjection> findSlotById(@Param("id") Long id);

    /**
     * Where a card sits: the list that holds it, that list's board, and the index within it.
     */
    interface CardSlotProjection {
        Long getListId();

        String getListName();

        Long getBoardId();

        Integer getPosition();
    }

    /**
     * Shift cards at or after {@code position} up by one, making room for an insert.
     *
     * <p>{@code clearAutomatically} so entities already loaded in this transaction do not keep
     * their stale positions and flush them back over this update; {@code flushAutomatically} so
     * pending inserts reach the database before the renumbering runs.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Card c SET c.position = c.position + 1 " +
           "WHERE c.list.id = :listId AND c.position >= :position")
    void incrementPositionsFrom(@Param("listId") Long listId, @Param("position") Integer position);

    /**
     * Close the gap left by a card leaving {@code position}. See {@link #incrementPositionsFrom}.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Card c SET c.position = c.position - 1 " +
           "WHERE c.list.id = :listId AND c.position > :position")
    void decrementPositionsAfter(@Param("listId") Long listId, @Param("position") Integer position);

    /**
     * Shift a run of cards down by one, used when a card moves to a later position in its list.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Card c SET c.position = c.position - 1 " +
           "WHERE c.list.id = :listId AND c.position > :fromPosition AND c.position <= :toPosition")
    void shiftDownBetween(@Param("listId") Long listId,
                          @Param("fromPosition") Integer fromPosition,
                          @Param("toPosition") Integer toPosition);

    /**
     * Shift a run of cards up by one, used when a card moves to an earlier position in its list.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Card c SET c.position = c.position + 1 " +
           "WHERE c.list.id = :listId AND c.position >= :toPosition AND c.position < :fromPosition")
    void shiftUpBetween(@Param("listId") Long listId,
                        @Param("fromPosition") Integer fromPosition,
                        @Param("toPosition") Integer toPosition);

    /**
     * Lightweight lookup: get the board ID for a card without loading the full entity graph.
     */
    @Query("SELECT c.list.board.id FROM Card c WHERE c.id = :cardId")
    Optional<Long> findBoardIdByCardId(@Param("cardId") Long cardId);

}
