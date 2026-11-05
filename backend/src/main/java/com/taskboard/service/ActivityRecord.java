package com.taskboard.service;

import com.taskboard.model.entity.ActivityType;
import com.taskboard.model.entity.Board;
import com.taskboard.model.entity.User;
import lombok.Builder;
import lombok.Singular;

import java.util.Map;

/**
 * Describes one activity to be logged.
 *
 * <p>Built fluently so callers no longer assemble a metadata {@code HashMap} by hand:
 * <pre>{@code
 * activityLogService.record(ActivityRecord.builder()
 *         .board(board)
 *         .user(user)
 *         .type(ActivityType.CARD_CREATED)
 *         .description(String.format("Card '%s' was created", card.getTitle()))
 *         .detail("card_title", card.getTitle())
 *         .build());
 * }</pre>
 *
 * @param user    the acting user, or {@code null} for system-initiated activity
 * @param details structured metadata, accumulated via {@code .detail(key, value)}
 * @see ActivityLogService#record(ActivityRecord)
 */
@Builder
public record ActivityRecord(
        Board board,
        User user,
        ActivityType type,
        String description,
        @Singular("detail") Map<String, Object> details
) {
}
