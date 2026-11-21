package com.taskboard.security;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.distributed.BucketProxy;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.lettuce.core.AbstractRedisClient;
import io.lettuce.core.RedisClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Redis-backed token buckets for request rate limiting.
 *
 * <p>Buckets live in Redis rather than in a local map, so the limit holds across instances and
 * cannot be outgrown by a client that varies its key — Redis expires each bucket once it has
 * refilled to full.
 *
 * <p>The {@link ProxyManager} is built on first use, not at startup: building it opens a Lettuce
 * connection, and an eager bean would stop the application from starting whenever Redis is down.
 * If Redis is unreachable the limiter <em>fails open</em> — a broker outage should not lock every
 * user out of logging in — and the failure is logged.
 */
@Slf4j
@Component
public class RateLimitBuckets {

    private static final String KEY_PREFIX = "ratelimit:";

    private final RedisConnectionFactory connectionFactory;
    private final BucketConfiguration configuration;

    /** Null until the first successful build; guarded by {@link #lock}. */
    private volatile ProxyManager<byte[]> proxyManager;
    private volatile boolean unavailable;
    private final Object lock = new Object();

    public RateLimitBuckets(
            RedisConnectionFactory connectionFactory,
            @Value("${taskboard.rate-limit.capacity:20}") long capacity,
            @Value("${taskboard.rate-limit.window:1m}") Duration window) {
        this.connectionFactory = connectionFactory;
        this.configuration = new BucketConfiguration(List.of(Bandwidth.simple(capacity, window)));
        log.info("Rate limiting configured: {} requests per {}", capacity, window);
    }

    /**
     * The bucket for one client, or empty when Redis cannot be reached.
     *
     * @param clientKey identifies the caller being limited (an IP address)
     */
    public Optional<BucketProxy> bucketFor(String clientKey) {
        ProxyManager<byte[]> manager = manager();
        if (manager == null) {
            return Optional.empty();
        }
        try {
            byte[] key = (KEY_PREFIX + clientKey).getBytes(StandardCharsets.UTF_8);
            return Optional.of(manager.builder().build(key, configuration));
        } catch (RuntimeException ex) {
            log.warn("Rate limit bucket unavailable for {}, allowing request: {}",
                    clientKey, ex.getMessage());
            return Optional.empty();
        }
    }

    private ProxyManager<byte[]> manager() {
        ProxyManager<byte[]> existing = proxyManager;
        if (existing != null || unavailable) {
            return existing;
        }
        synchronized (lock) {
            if (proxyManager == null && !unavailable) {
                proxyManager = build();
                unavailable = proxyManager == null;
            }
            return proxyManager;
        }
    }

    private ProxyManager<byte[]> build() {
        try {
            if (!(connectionFactory instanceof LettuceConnectionFactory lettuce)) {
                log.warn("Rate limiting disabled: expected a Lettuce connection factory but found {}",
                        connectionFactory.getClass().getName());
                return null;
            }
            AbstractRedisClient client = lettuce.getRequiredNativeClient();
            if (!(client instanceof RedisClient redisClient)) {
                log.warn("Rate limiting disabled: unsupported Redis client {}",
                        client.getClass().getName());
                return null;
            }
            return Bucket4jLettuce.casBasedBuilder(redisClient)
                    .expirationAfterWrite(ExpirationAfterWriteStrategy
                            .basedOnTimeForRefillingBucketUpToMax(Duration.ofMinutes(1)))
                    .build();
        } catch (RuntimeException ex) {
            log.warn("Rate limiting disabled: could not connect to Redis ({})", ex.getMessage());
            return null;
        }
    }
}
