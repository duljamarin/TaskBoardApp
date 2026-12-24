package com.taskboard.model.dto.response;

import java.io.Serializable;

/**
 * Summary statistics across boards and cards.
 *
 * <p>Component names match the keys the previous {@code Map.of(...)} response used, so the JSON is
 * unchanged for the client.
 */
public record AnalyticsOverviewResponse(
        long totalCardsCreated,
        long totalCardsMoved,
        long totalBoardsCreated,
        long totalListsCreated,
        double avgMovesPerCard,
        long timestamp
) implements Serializable {
}
