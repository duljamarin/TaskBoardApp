package com.taskboard.service;

import com.taskboard.model.dto.response.ActivityLogDTO;
import com.taskboard.model.entity.ActivityLog;
import com.taskboard.model.entity.User;
import com.taskboard.repository.ActivityLogRepository;
import com.taskboard.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;

/**
 * Service for activity logging operations.
 * Tracks all significant actions performed on boards and cards.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ActivityLogService {

    private final ActivityLogRepository activityLogRepository;
    private final UserRepository userRepository;

    /**
     * Persist an activity described by an {@link ActivityRecord}.
     *
     * <p>The actor is resolved to a reference rather than fetched: the row stores only the foreign
     * key, so logging an action costs no extra select.
     */
    @Transactional
    public void record(ActivityRecord record) {
        log.debug("Logging activity: {} - {}", record.type(), record.description());

        ActivityLog activityLog = ActivityLog.builder()
                .board(record.board())
                .user(actor(record.userId()))
                .activityType(record.type())
                .description(record.description())
                .metadata(new HashMap<>(record.details()))
                .build();

        activityLogRepository.save(activityLog);
        log.debug("Activity logged with id: {}", activityLog.getId());
    }

    /**
     * The user an activity entry is attributed to, as a reference so logging costs no select.
     */
    private User actor(Long userId) {
        return userId == null ? null : userRepository.getReferenceById(userId);
    }

    /**
     * Get recent activity for a board.
     */
    @Transactional(readOnly = true)
    public List<ActivityLogDTO> getRecentActivity(Long boardId, int limit) {
        log.debug("Fetching recent activity for board: {} (limit: {})", boardId, limit);

        Pageable pageable = PageRequest.of(0, limit);
        return activityLogRepository.findRecentByBoardId(boardId, pageable).stream()
                .map(ActivityLogDTO::from)
                .toList();
    }

    /**
     * Get activity count for a board.
     */
    @Transactional(readOnly = true)
    public long getActivityCount(Long boardId) {
        return activityLogRepository.countByBoardId(boardId);
    }
}
