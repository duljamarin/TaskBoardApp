package com.taskboard.model.dto.response;

import java.io.Serializable;

/**
 * Outcome of an admin metrics reset.
 *
 * <p>Component names match the keys the previous {@code Map.of(...)} response used, so the JSON is
 * unchanged for the client.
 */
public record MetricsResetResponse(
        String message,
        long removed,
        long timestamp
) implements Serializable {
}
