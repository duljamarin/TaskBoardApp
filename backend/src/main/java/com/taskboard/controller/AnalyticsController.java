package com.taskboard.controller;

import com.taskboard.model.dto.response.AnalyticsMetricsResponse;
import com.taskboard.model.dto.response.AnalyticsOverviewResponse;
import com.taskboard.model.dto.response.BoardAnalyticsResponse;
import com.taskboard.model.dto.response.CardAnalyticsResponse;
import com.taskboard.model.dto.response.MetricsResetResponse;
import com.taskboard.service.AnalyticsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * REST controller for analytics and metrics.
 *
 * <p>A thin delegate over {@link AnalyticsService}. It previously injected
 * {@code AnalyticsConsumer} — a {@code @RabbitListener} — and used it as a query service, and did
 * its own averaging and per-priority aggregation inline.
 *
 * <p>Note that the read endpoints carry no authorization beyond being authenticated; only
 * {@link #resetMetrics()} is restricted. Whether the figures should be elevated-only is a product
 * decision, not a refactor.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/analytics")
@RequiredArgsConstructor
public class AnalyticsController {

    private final AnalyticsService analyticsService;

    /**
     * Get all analytics metrics.
     */
    @GetMapping
    public ResponseEntity<AnalyticsMetricsResponse> getAllMetrics() {
        return ResponseEntity.ok(analyticsService.getAllMetrics());
    }

    /**
     * Get overview metrics (summary statistics).
     */
    @GetMapping("/overview")
    public ResponseEntity<AnalyticsOverviewResponse> getOverview() {
        return ResponseEntity.ok(analyticsService.getOverview());
    }

    /**
     * Get card-specific metrics.
     */
    @GetMapping("/cards")
    public ResponseEntity<CardAnalyticsResponse> getCardMetrics() {
        return ResponseEntity.ok(analyticsService.getCardMetrics());
    }

    /**
     * Get board-specific metrics.
     */
    @GetMapping("/boards")
    public ResponseEntity<BoardAnalyticsResponse> getBoardMetrics() {
        return ResponseEntity.ok(analyticsService.getBoardMetrics());
    }

    /**
     * Reset all analytics metrics.
     *
     * <p>DELETE only and admin only: as a GET this was reachable by any authenticated user, and by
     * anything that follows links — a prefetch or a crawler could wipe the metrics.
     */
    @DeleteMapping("/reset")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<MetricsResetResponse> resetMetrics() {
        return ResponseEntity.ok(analyticsService.resetMetrics());
    }
}
