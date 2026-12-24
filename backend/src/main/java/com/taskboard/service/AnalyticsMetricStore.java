package com.taskboard.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Redis-backed counters for analytics.
 *
 * <p>Extracted from {@code AnalyticsConsumer}, which had grown a second job: it both incremented
 * these counters from the message queue and served them to {@code AnalyticsController}, so a REST
 * controller had to depend on a {@code @RabbitListener}. The store is now the one thing that knows
 * the key layout, written by the consumer and read by {@link AnalyticsService}.
 *
 * <p>Read failures are logged and degrade to partial or empty results: a metrics dashboard is not
 * worth failing a request over. Writes are left to propagate so a failed increment is visible.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnalyticsMetricStore {

    private static final String METRIC_KEY_PREFIX = "analytics:";

    private final StringRedisTemplate redisTemplate;

    public void increment(String metricName) {
        redisTemplate.opsForValue().increment(METRIC_KEY_PREFIX + metricName);
    }

    public long get(String metricName) {
        return parseCounter(redisTemplate.opsForValue().get(METRIC_KEY_PREFIX + metricName));
    }

    public Map<String, Long> getAll() {
        List<String> keys = metricKeys();
        if (keys.isEmpty()) {
            return Map.of();
        }

        Map<String, Long> metrics = new LinkedHashMap<>();
        try {
            // One MGET rather than a GET per key: a few hundred metrics otherwise cost a few
            // hundred round trips.
            List<String> values = redisTemplate.opsForValue().multiGet(keys);
            for (int i = 0; i < keys.size(); i++) {
                String value = values == null ? null : values.get(i);
                metrics.put(keys.get(i).substring(METRIC_KEY_PREFIX.length()),
                        parseCounter(value));
            }
        } catch (Exception e) {
            log.error("Error reading Redis analytics metrics: {}", e.getMessage());
        }
        return metrics;
    }

    /**
     * Delete every analytics counter.
     *
     * @return how many keys were removed
     */
    public long reset() {
        List<String> keys = metricKeys();
        if (keys.isEmpty()) {
            return 0;
        }
        // UNLINK, not DEL: reclaiming the keys happens on a background thread.
        Long removed = redisTemplate.unlink(keys);
        return removed == null ? 0 : removed;
    }

    /**
     * Every analytics key, collected with SCAN. {@code KEYS} would block Redis for the whole
     * sweep, which stalls every other client on a single-threaded server.
     */
    private List<String> metricKeys() {
        ScanOptions options = ScanOptions.scanOptions()
                .match(METRIC_KEY_PREFIX + "*")
                .count(100)
                .build();
        List<String> keys = new ArrayList<>();
        try (Cursor<String> cursor = redisTemplate.scan(options)) {
            while (cursor.hasNext()) {
                keys.add(cursor.next());
            }
        } catch (Exception e) {
            log.error("Error scanning Redis analytics metrics: {}", e.getMessage());
        }
        return keys;
    }

    private static long parseCounter(String value) {
        if (value == null) {
            return 0;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            log.warn("Ignoring non-numeric analytics counter value: {}", value);
            return 0;
        }
    }
}
