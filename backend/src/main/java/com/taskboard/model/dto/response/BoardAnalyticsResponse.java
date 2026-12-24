package com.taskboard.model.dto.response;

import java.io.Serializable;

/**
 * Board-specific counters.
 *
 * <p>Component names match the keys the previous {@code Map.of(...)} response used, so the JSON is
 * unchanged for the client.
 */
public record BoardAnalyticsResponse(
        long totalCreated,
        long timestamp
) implements Serializable {
}
