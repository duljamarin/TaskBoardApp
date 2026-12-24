package com.taskboard.service;

import com.taskboard.model.dto.response.AnalyticsMetricsResponse;
import com.taskboard.model.dto.response.AnalyticsOverviewResponse;
import com.taskboard.model.dto.response.BoardAnalyticsResponse;
import com.taskboard.model.dto.response.CardAnalyticsResponse;
import com.taskboard.model.dto.response.MetricsResetResponse;
import com.taskboard.model.entity.Priority;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Read model for the analytics endpoints.
 *
 * <p>Holds the derived-metric arithmetic that used to sit in {@code AnalyticsController}, and is
 * the only thing that combines the Redis counters with database counts.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnalyticsService {

    private static final String CARDS_CREATED = "cards_created_total";
    private static final String CARDS_MOVED = "cards_moved_total";
    private static final String BOARDS_CREATED = "boards_created_total";
    private static final String CARDS_CREATED_PRIORITY_PREFIX = "cards_created_priority_";

    private final AnalyticsMetricStore metricStore;
    private final ListService listService;

    public AnalyticsMetricsResponse getAllMetrics() {
        log.debug("Fetching all analytics metrics");
        return new AnalyticsMetricsResponse(metricStore.getAll(), now());
    }

    public AnalyticsOverviewResponse getOverview() {
        log.debug("Fetching analytics overview");

        long totalCards = metricStore.get(CARDS_CREATED);
        long totalMoves = metricStore.get(CARDS_MOVED);

        return new AnalyticsOverviewResponse(
                totalCards,
                totalMoves,
                metricStore.get(BOARDS_CREATED),
                listService.countAllLists(),
                averageMovesPerCard(totalCards, totalMoves),
                now());
    }

    public CardAnalyticsResponse getCardMetrics() {
        log.debug("Fetching card analytics");
        return new CardAnalyticsResponse(
                metricStore.get(CARDS_CREATED),
                metricStore.get(CARDS_MOVED),
                priorityDistribution(),
                now());
    }

    public BoardAnalyticsResponse getBoardMetrics() {
        log.debug("Fetching board analytics");
        return new BoardAnalyticsResponse(metricStore.get(BOARDS_CREATED), now());
    }

    public MetricsResetResponse resetMetrics() {
        log.warn("Resetting all analytics metrics");
        return new MetricsResetResponse(
                "All metrics have been reset",
                metricStore.reset(),
                now());
    }

    /**
     * Moves per card, to two decimal places, or zero when no card has been created yet.
     */
    private static double averageMovesPerCard(long totalCards, long totalMoves) {
        if (totalCards <= 0) {
            return 0;
        }
        return Math.round(((double) totalMoves / totalCards) * 100.0) / 100.0;
    }

    /**
     * Counts per priority, derived from the enum so a new priority is included automatically.
     */
    private Map<String, Long> priorityDistribution() {
        return Arrays.stream(Priority.values())
                .collect(Collectors.toMap(
                        priority -> priority.name().toLowerCase(),
                        priority -> metricStore.get(
                                CARDS_CREATED_PRIORITY_PREFIX + priority.name().toLowerCase()),
                        (a, b) -> a,
                        LinkedHashMap::new));
    }

    private static long now() {
        return System.currentTimeMillis();
    }
}
