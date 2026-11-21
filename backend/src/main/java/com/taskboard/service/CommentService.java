package com.taskboard.service;

import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.request.CreateCommentRequest;
import com.taskboard.model.dto.response.CommentDTO;
import com.taskboard.model.entity.ActivityType;
import com.taskboard.model.entity.Card;
import com.taskboard.model.entity.Comment;
import com.taskboard.model.entity.User;
import com.taskboard.repository.CardRepository;
import com.taskboard.repository.CommentRepository;
import com.taskboard.repository.UserRepository;
import com.taskboard.service.event.CommentAddedAppEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Service for card comment operations.
 *
 * <p>Cache strategy: comments are cached under "comments::{cardId}" independently of boards.
 * Adding, editing or deleting a comment evicts ONLY "comments::{cardId}".
 *
 * <p>All three write paths evict through {@code @CacheEvict}, so the eviction runs through the
 * transaction-aware cache manager and therefore after commit. Evicting by hand mid-transaction —
 * as the edit and delete paths used to — let a concurrent reader repopulate the entry with
 * uncommitted data and keep serving it for the rest of the TTL.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CommentService {

    private static final String COMMENTS_CACHE = "comments";

    /** How much of a comment is carried in the notification preview. */
    private static final int PREVIEW_LENGTH = 100;

    private final CommentRepository commentRepository;
    private final CardRepository cardRepository;
    private final UserRepository userRepository;
    private final ActivityLogService activityLogService;
    private final ApplicationEventPublisher eventPublisher;

    @Cacheable(value = COMMENTS_CACHE, key = "#cardId")
    @Transactional(readOnly = true)
    public List<CommentDTO> getCommentsByCardId(Long cardId) {
        log.debug("Fetching comments for card {} from database", cardId);
        if (!cardRepository.existsById(cardId)) {
            throw new ResourceNotFoundException("Card", "id", cardId);
        }
        return commentRepository.findByCardIdWithAuthor(cardId)
                .stream()
                .map(CommentDTO::from)
                .toList();
    }

    @CacheEvict(value = COMMENTS_CACHE, key = "#cardId")
    @Transactional
    public CommentDTO addComment(Long cardId, CreateCommentRequest request, Long authorId) {
        log.info("Adding comment to card {} by user {}", cardId, authorId);
        Card card = cardRepository.findByIdWithDetails(cardId)
                .orElseThrow(() -> new ResourceNotFoundException("Card", "id", cardId));
        User author = userRepository.findById(authorId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", authorId));

        Comment comment = Comment.builder()
                .card(card)
                .author(author)
                .content(request.content())
                .build();
        comment = commentRepository.save(comment);
        log.info("Created comment {} on card '{}'", comment.getId(), card.getTitle());

        activityLogService.record(ActivityRecord.builder()
                .board(card.getBoard())
                .user(author)
                .type(ActivityType.COMMENT_ADDED)
                .description("'%s' commented on card '%s'".formatted(
                        author.getUsername(), card.getTitle()))
                .detail("comment_id", comment.getId())
                .detail("author", author.getUsername())
                .build());

        CommentDTO commentDTO = CommentDTO.from(comment);
        eventPublisher.publishEvent(CommentAddedAppEvent.builder()
                .commentId(comment.getId())
                .cardId(card.getId())
                .cardTitle(card.getTitle())
                .boardId(card.getBoard().getId())
                .boardName(card.getBoard().getName())
                .authorId(author.getId())
                .authorUsername(author.getUsername())
                .contentPreview(preview(comment.getContent()))
                .commentDTO(commentDTO)
                .build());

        return commentDTO;
    }

    /**
     * Edit a comment. Only the author may edit; admins can delete but not rewrite someone's words.
     */
    @CacheEvict(value = COMMENTS_CACHE, key = "#result.cardId()")
    @Transactional
    public CommentDTO updateComment(Long commentId, CreateCommentRequest request, Long requestingUserId) {
        Comment comment = findCommentOrThrow(commentId);
        requireAuthor(comment, requestingUserId);
        comment.setContent(request.content());
        comment.setEdited(true);
        comment = commentRepository.save(comment);
        log.info("Updated comment {} on card {}", commentId, comment.getCard().getId());
        return CommentDTO.from(comment);
    }

    /**
     * Delete a comment, returning the card whose thread was affected so the cache key can be
     * derived from the result.
     *
     * @return the id of the card the comment belonged to
     */
    @CacheEvict(value = COMMENTS_CACHE, key = "#result")
    @Transactional
    public Long deleteComment(Long commentId, Long requestingUserId, boolean isAdmin) {
        Comment comment = findCommentOrThrow(commentId);
        boolean isAuthor = comment.getAuthor() != null
                && comment.getAuthor().getId().equals(requestingUserId);
        if (!isAuthor && !isAdmin) {
            throw new AccessDeniedException("You can only delete your own comments");
        }
        Long cardId = comment.getCard().getId();
        commentRepository.delete(comment);
        log.info("Deleted comment {} on card {}", commentId, cardId);
        return cardId;
    }

    private static String preview(String content) {
        return content.length() > PREVIEW_LENGTH
                ? content.substring(0, PREVIEW_LENGTH) + "..."
                : content;
    }

    private Comment findCommentOrThrow(Long commentId) {
        return commentRepository.findById(commentId)
                .orElseThrow(() -> new ResourceNotFoundException("Comment", "id", commentId));
    }

    private void requireAuthor(Comment comment, Long userId) {
        if (comment.getAuthor() == null || !comment.getAuthor().getId().equals(userId)) {
            throw new AccessDeniedException("You can only edit your own comments");
        }
    }
}
