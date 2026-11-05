package com.taskboard.model.dto.response;

import com.taskboard.model.entity.Notification;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * DTO for a user notification.
 */
@Builder
public record NotificationDTO(
        Long id,
        String type,
        String title,
        String message,
        Long referenceId,
        String referenceType,
        boolean read,
        LocalDateTime createdAt
) {

    /**
     * Convert a Notification entity to a NotificationDTO, flattening the type enum to its name.
     */
    public static NotificationDTO from(Notification notification) {
        return NotificationDTO.builder()
                .id(notification.getId())
                .type(notification.getType().name())
                .title(notification.getTitle())
                .message(notification.getMessage())
                .referenceId(notification.getReferenceId())
                .referenceType(notification.getReferenceType())
                .read(notification.getRead())
                .createdAt(notification.getCreatedAt())
                .build();
    }
}
