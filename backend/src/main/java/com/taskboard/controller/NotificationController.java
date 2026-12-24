package com.taskboard.controller;

import com.taskboard.model.dto.response.NotificationDTO;
import com.taskboard.model.entity.NotificationType;
import com.taskboard.security.CurrentUser;
import com.taskboard.security.UserPrincipal;
import com.taskboard.service.NotificationService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/v1/notifications")
@RequiredArgsConstructor
@Validated
public class NotificationController {

    private final NotificationService notificationService;

    /**
     * Diagnostic: create a test notification directly (bypasses RabbitMQ).
     * Restricted to admins only.
     */
    @PostMapping("/test")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<NotificationDTO> sendTestNotification(
            @CurrentUser UserPrincipal user) {
        log.info("Creating test notification for user {} (id={})", user.getUsername(), user.id());
        NotificationDTO dto = notificationService.createNotification(
                user.id(),
                NotificationType.CARD_ASSIGNED,
                "Test notification",
                "This is a test notification to verify the pipeline works.",
                null, null);
        return ResponseEntity.ok(dto);
    }

    /**
     * The notification feed, newest first. {@code size} is bounded so a single request cannot ask
     * for the caller's entire history.
     */
    @GetMapping
    public ResponseEntity<Page<NotificationDTO>> getNotifications(
            @CurrentUser UserPrincipal user,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok(notificationService.getNotifications(user.id(), PageRequest.of(page, size)));
    }

    @GetMapping("/unread")
    public ResponseEntity<List<NotificationDTO>> getUnreadNotifications(
            @CurrentUser UserPrincipal user) {
        return ResponseEntity.ok(notificationService.getUnreadNotifications(user.id()));
    }

    @GetMapping("/unread/count")
    public ResponseEntity<Map<String, Long>> getUnreadCount(
            @CurrentUser UserPrincipal user) {
        return ResponseEntity.ok(Map.of("count", notificationService.getUnreadCount(user.id())));
    }

    @PatchMapping("/{id}/read")
    public ResponseEntity<NotificationDTO> markAsRead(
            @PathVariable Long id,
            @CurrentUser UserPrincipal user) {
        return ResponseEntity.ok(notificationService.markAsRead(id, user.id()));
    }

    @PatchMapping("/read-all")
    public ResponseEntity<Map<String, Integer>> markAllAsRead(
            @CurrentUser UserPrincipal user) {
        return ResponseEntity.ok(Map.of("updated", notificationService.markAllAsRead(user.id())));
    }
}
