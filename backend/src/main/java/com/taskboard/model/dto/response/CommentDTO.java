package com.taskboard.model.dto.response;

import com.taskboard.model.entity.Comment;
import com.taskboard.model.entity.User;
import lombok.Builder;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * DTO for a card comment. Serializable for Redis caching.
 */
@Builder
public record CommentDTO(
        Long id,
        Long cardId,
        Long authorId,
        String authorUsername,
        String authorFullName,
        String content,
        Boolean edited,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) implements Serializable {

    /**
     * Convert a Comment entity to a CommentDTO. Reads the lazy {@code author} and {@code card}
     * associations — see {@code CommentRepository.findByCardIdWithAuthor}.
     */
    public static CommentDTO from(Comment comment) {
        User author = comment.getAuthor();
        return CommentDTO.builder()
                .id(comment.getId())
                .cardId(comment.getCard().getId())
                .authorId(author != null ? author.getId() : null)
                .authorUsername(author != null ? author.getUsername() : null)
                .authorFullName(author != null ? author.getFullName() : null)
                .content(comment.getContent())
                .edited(comment.getEdited())
                .createdAt(comment.getCreatedAt())
                .updatedAt(comment.getUpdatedAt())
                .build();
    }
}
