package com.taskboard.service.event;

import com.taskboard.model.dto.response.NotificationDTO;
import lombok.Builder;

/**
 * Published after a notification row is written.
 *
 * <p>Delivered to the recipient after commit. Sending from inside the transaction showed the user
 * a notification that a rollback then threw away.
 */
@Builder
public record NotificationCreatedAppEvent(
        Long userId,
        NotificationDTO notification
) {
}
