package com.taskboard.repository;

import com.taskboard.model.entity.BoardMember;
import com.taskboard.model.entity.BoardMemberRole;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface BoardMemberRepository extends JpaRepository<BoardMember, Long> {

    boolean existsByBoardIdAndUserId(Long boardId, Long userId);

    Optional<BoardMember> findByBoardIdAndUserId(Long boardId, Long userId);

    /**
     * Members of a board with their {@code user} eagerly loaded.
     *
     * <p>{@code BoardMemberDTO.from} reads the username and full name, so without this fetch each
     * member costs an extra select.
     */
    @Query("SELECT bm FROM BoardMember bm JOIN FETCH bm.user WHERE bm.board.id = :boardId")
    List<BoardMember> findByBoardIdWithUser(@Param("boardId") Long boardId);

    /**
     * Members of several boards in one query, with {@code user} and {@code board} eagerly loaded.
     *
     * <p>{@code board} is fetched too so callers can group the result by board id without
     * initialising a proxy per row.
     */
    @Query("SELECT bm FROM BoardMember bm JOIN FETCH bm.user JOIN FETCH bm.board " +
           "WHERE bm.board.id IN :boardIds")
    List<BoardMember> findByBoardIdInWithUser(@Param("boardIds") List<Long> boardIds);

    @Query("SELECT bm.user.id FROM BoardMember bm WHERE bm.board.id = :boardId")
    List<Long> findUserIdsByBoardId(@Param("boardId") Long boardId);

    @Query("SELECT bm.role FROM BoardMember bm WHERE bm.board.id = :boardId AND bm.user.id = :userId")
    Optional<BoardMemberRole> findRoleByBoardIdAndUserId(@Param("boardId") Long boardId, @Param("userId") Long userId);

    void deleteByBoardIdAndUserId(Long boardId, Long userId);
}
