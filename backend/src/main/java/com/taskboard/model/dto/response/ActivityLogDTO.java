package com.taskboard.model.dto.response;

import com.taskboard.model.entity.ActivityLog;
import com.taskboard.model.entity.ActivityType;
import com.taskboard.model.entity.User;
import lombok.Builder;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * Data Transfer Object for ActivityLog entity.
 */
@Builder
public record ActivityLogDTO(
        Long id,
        Long boardId,
        String boardName,
        Long userId,
        String username,
        ActivityType activityType,
        String description,
        Map<String, Object> metadata,
        LocalDateTime createdAt
) implements Serializable {

    public ActivityLogDTO {
        // Not copied defensively: persisted metadata is free-form JSON and may contain null values,
        // which Map.copyOf rejects.
        metadata = metadata == null ? Map.of() : metadata;
    }

    /**
     * Convert an ActivityLog entity to an ActivityLogDTO. Reads the lazy {@code board} and
     * {@code user} associations; {@code user} is null for system-initiated activity.
     */
    public static ActivityLogDTO from(ActivityLog activityLog) {
        User user = activityLog.getUser();
        return ActivityLogDTO.builder()
                .id(activityLog.getId())
                .boardId(activityLog.getBoard().getId())
                .boardName(activityLog.getBoard().getName())
                .userId(user != null ? user.getId() : null)
                .username(user != null ? user.getUsername() : null)
                .activityType(activityLog.getActivityType())
                .description(activityLog.getDescription())
                .metadata(activityLog.getMetadata())
                .createdAt(activityLog.getCreatedAt())
                .build();
    }
}
