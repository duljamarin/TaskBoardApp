package com.taskboard.model.dto.response;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Card-specific counters, including the per-priority breakdown.
 *
 * <p>Component names match the keys the previous {@code Map.of(...)} response used, so the JSON is
 * unchanged for the client. The distribution keeps insertion order so priorities are reported in
 * enum order rather than hash order.
 */
public record CardAnalyticsResponse(
        long totalCreated,
        long totalMoved,
        Map<String, Long> priorityDistribution,
        long timestamp
) implements Serializable {

    public CardAnalyticsResponse {
        priorityDistribution = priorityDistribution == null
                ? Map.of()
                : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(priorityDistribution));
    }
}
