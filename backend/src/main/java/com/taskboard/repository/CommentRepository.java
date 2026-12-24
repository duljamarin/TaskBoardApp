package com.taskboard.repository;
import com.taskboard.model.entity.Comment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Optional;
/**
 * Repository for Comment entity.
 * Uses LEFT JOIN FETCH on author to prevent N+1 when rendering author info.
 * The composite index (card_id, created_at ASC) makes every query O(log n).
 */
@Repository
public interface CommentRepository extends JpaRepository<Comment, Long> {
    /**
     * Fetch the full comment thread for a card with author eagerly loaded.
     * This is the primary read path - result is cached by CommentService.
     */
    @Query("SELECT c FROM Comment c LEFT JOIN FETCH c.author WHERE c.card.id = :cardId ORDER BY c.createdAt ASC")
    List<Comment> findByCardIdWithAuthor(@Param("cardId") Long cardId);

    /**
     * Whether the given user wrote the comment, decided in SQL so an authorization check costs one
     * scalar query instead of loading the whole Comment.
     *
     * <p>The three outcomes stay distinguishable, which a bare author-id projection could not do:
     * an empty Optional means no such comment (callers raise 404), {@code false} means it exists
     * but belongs to someone else, and a null author compares as {@code false}.
     */
    @Query("SELECT CASE WHEN c.author.id = :userId THEN true ELSE false END " +
           "FROM Comment c WHERE c.id = :commentId")
    Optional<Boolean> isAuthoredBy(@Param("commentId") Long commentId, @Param("userId") Long userId);
}
