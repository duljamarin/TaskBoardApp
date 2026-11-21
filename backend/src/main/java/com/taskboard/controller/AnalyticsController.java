package com.taskboard.controller;

import com.taskboard.messaging.consumer.AnalyticsConsumer;
import com.taskboard.model.entity.Priority;
import com.taskboard.service.ListService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;


/**
 * REST controller for analytics and metrics.
 * Exposes collected metrics from the AnalyticsConsumer.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/analytics")
@RequiredArgsConstructor
public class AnalyticsController {

    private final AnalyticsConsumer analyticsConsumer;
    private final ListService listService;

    /**
     * Get all analytics metrics.
     */
    @GetMapping
    public ResponseEntity<Map<String, Object>> getAllMetrics() {
        log.debug("Fetching all analytics metrics");

        return ResponseEntity.ok(Map.of(
                "metrics", analyticsConsumer.getAllMetrics(),
                "timestamp", System.currentTimeMillis()));
    }

    /**
     * Get overview metrics (summary statistics).
     */
    @GetMapping("/overview")
    public ResponseEntity<Map<String, Object>> getOverview() {
        log.debug("Fetching analytics overview");

        long totalCards = analyticsConsumer.getMetric("cards_created_total");
        long totalMoves = analyticsConsumer.getMetric("cards_moved_total");
        double avgMovesPerCard = totalCards > 0 ? (double) totalMoves / totalCards : 0;

        return ResponseEntity.ok(Map.of(
                "totalCardsCreated", totalCards,
                "totalCardsMoved", totalMoves,
                "totalBoardsCreated", analyticsConsumer.getMetric("boards_created_total"),
                "totalListsCreated", listService.countAllLists(),
                "avgMovesPerCard", Math.round(avgMovesPerCard * 100.0) / 100.0,
                "timestamp", System.currentTimeMillis()));
    }

    /**
     * Get card-specific metrics.
     */
    @GetMapping("/cards")
    public ResponseEntity<Map<String, Object>> getCardMetrics() {
        log.debug("Fetching card analytics");

        return ResponseEntity.ok(Map.of(
                "totalCreated", analyticsConsumer.getMetric("cards_created_total"),
                "totalMoved", analyticsConsumer.getMetric("cards_moved_total"),
                "priorityDistribution", priorityDistribution(),
                "timestamp", System.currentTimeMillis()));
    }

    /**
     * Get board-specific metrics.
     */
    @GetMapping("/boards")
    public ResponseEntity<Map<String, Object>> getBoardMetrics() {
        log.debug("Fetching board analytics");

        return ResponseEntity.ok(Map.of(
                "totalCreated", analyticsConsumer.getMetric("boards_created_total"),
                "timestamp", System.currentTimeMillis()));
    }

    /**
     * Reset all analytics metrics.
     *
     * <p>DELETE only and admin only: as a GET this was reachable by any authenticated user, and by
     * anything that follows links — a prefetch or a crawler could wipe the metrics.
     */
    @DeleteMapping("/reset")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> resetMetrics() {
        log.warn("Resetting all analytics metrics");

        long removed = analyticsConsumer.resetMetrics();

        return ResponseEntity.ok(Map.of(
                "message", "All metrics have been reset",
                "removed", removed,
                "timestamp", System.currentTimeMillis()));
    }

    /**
     * Counts per priority, derived from the enum so a new priority is included automatically.
     */
    private Map<String, Long> priorityDistribution() {
        return Arrays.stream(Priority.values())
                .collect(Collectors.toMap(
                        priority -> priority.name().toLowerCase(),
                        priority -> analyticsConsumer.getMetric(
                                "cards_created_priority_" + priority.name().toLowerCase()),
                        (a, b) -> a,
                        LinkedHashMap::new));
    }
}
