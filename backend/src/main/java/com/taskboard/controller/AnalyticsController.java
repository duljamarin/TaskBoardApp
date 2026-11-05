package com.taskboard.controller;

import com.taskboard.messaging.consumer.AnalyticsConsumer;
import com.taskboard.service.ListService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Set;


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
    private final StringRedisTemplate redisTemplate;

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
                "priorityDistribution", Map.of(
                        "low", analyticsConsumer.getMetric("cards_created_priority_low"),
                        "medium", analyticsConsumer.getMetric("cards_created_priority_medium"),
                        "high", analyticsConsumer.getMetric("cards_created_priority_high")),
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
     * Reset all analytics metrics in Redis.
     *
     * Supports both DELETE and GET for backward compatibility.
     */
    @RequestMapping(value = "/reset", method = {RequestMethod.DELETE, RequestMethod.GET})
    public ResponseEntity<Map<String, String>> resetMetrics() {
        log.warn("Resetting all analytics metrics");

        Set<String> keys = redisTemplate.keys("analytics:*");
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }

        return ResponseEntity.ok(Map.of(
                "message", "All metrics have been reset",
                "timestamp", String.valueOf(System.currentTimeMillis())));
    }
}
