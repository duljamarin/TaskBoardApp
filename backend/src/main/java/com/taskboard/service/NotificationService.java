package com.taskboard.service;

import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.response.NotificationDTO;
import com.taskboard.model.entity.Notification;
import com.taskboard.model.entity.NotificationType;
import com.taskboard.model.entity.User;
import com.taskboard.repository.NotificationRepository;
import com.taskboard.repository.UserRepository;
import com.taskboard.service.event.NotificationCreatedAppEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional
    public NotificationDTO createNotification(Long userId, NotificationType type, String title,
                                               String message, Long referenceId, String referenceType) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", userId));

        Notification notification = Notification.builder()
                .user(user)
                .type(type)
                .title(title)
                .message(message)
                .referenceId(referenceId)
                .referenceType(referenceType)
                .build();

        notification = notificationRepository.save(notification);
        NotificationDTO dto = NotificationDTO.from(notification);

        // Pushed to the client after commit, so a rollback cannot leave a phantom notification
        // on screen.
        eventPublisher.publishEvent(NotificationCreatedAppEvent.builder()
                .userId(userId)
                .notification(dto)
                .build());

        log.info("Notification created for user {}: {} - {}", userId, type, title);
        return dto;
    }

    @Transactional(readOnly = true)
    public Page<NotificationDTO> getNotifications(Long userId, Pageable pageable) {
        return notificationRepository.findByUserIdOrderByCreatedAtDesc(userId, pageable)
                .map(NotificationDTO::from);
    }

    @Transactional(readOnly = true)
    public List<NotificationDTO> getUnreadNotifications(Long userId) {
        return notificationRepository.findByUserIdAndReadFalseOrderByCreatedAtDesc(userId)
                .stream()
                .map(NotificationDTO::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public long getUnreadCount(Long userId) {
        return notificationRepository.countByUserIdAndReadFalse(userId);
    }

    /**
     * Mark one of the caller's own notifications as read.
     *
     * <p>Scoped by user id in the query rather than loaded and then compared, so another user's
     * notification is indistinguishable from one that does not exist — a 404 either way, instead
     * of confirming the row exists.
     */
    @Transactional
    public NotificationDTO markAsRead(Long notificationId, Long userId) {
        Notification notification = notificationRepository.findByIdAndUserId(notificationId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Notification", "id", notificationId));

        notification.setRead(true);
        notification = notificationRepository.save(notification);
        return NotificationDTO.from(notification);
    }

    @Transactional
    public int markAllAsRead(Long userId) {
        return notificationRepository.markAllAsReadByUserId(userId);
    }

}
