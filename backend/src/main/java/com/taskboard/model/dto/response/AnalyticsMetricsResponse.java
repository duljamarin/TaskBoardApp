package com.taskboard.model.dto.response;

import java.io.Serializable;
import java.util.Map;

/**
 * Every analytics counter, as raw name/value pairs.
 *
 * <p>Component names match the keys the previous {@code Map.of(...)} response used, so the JSON is
 * unchanged for the client.
 */
public record AnalyticsMetricsResponse(
        Map<String, Long> metrics,
        long timestamp
) implements Serializable {

    public AnalyticsMetricsResponse {
        metrics = metrics == null ? Map.of() : Map.copyOf(metrics);
    }
}
