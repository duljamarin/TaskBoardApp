package com.taskboard.security;

import io.github.bucket4j.ConsumptionProbe;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;

/**
 * Rate limiting filter for authentication endpoints.
 *
 * <p>Limits requests per client IP on {@code /api/v1/auth/**} to blunt credential stuffing.
 *
 * <p>The client is identified by {@link HttpServletRequest#getRemoteAddr()} and never by
 * {@code X-Forwarded-For} directly: that header is client-supplied, so trusting it lets a caller
 * mint a fresh bucket per request. Behind a reverse proxy, set
 * {@code server.forward-headers-strategy=framework} so the container rewrites the remote address
 * from headers it is configured to trust.
 */
@Slf4j
@RequiredArgsConstructor
public class RateLimitingFilter extends OncePerRequestFilter {

    private static final String AUTH_PATH_PREFIX = "/api/v1/auth/";

    private final RateLimitBuckets buckets;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (!request.getRequestURI().startsWith(AUTH_PATH_PREFIX)) {
            filterChain.doFilter(request, response);
            return;
        }

        String clientIp = request.getRemoteAddr();
        ConsumptionProbe probe = buckets.bucketFor(clientIp)
                .map(bucket -> bucket.tryConsumeAndReturnRemaining(1))
                .orElse(null);

        if (probe != null && !probe.isConsumed()) {
            long retryAfterSeconds = Math.max(1,
                    Duration.ofNanos(probe.getNanosToWaitForRefill()).toSeconds());
            log.warn("Rate limit exceeded for IP: {} on path: {}", clientIp, request.getRequestURI());
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType("application/json");
            response.setHeader("Retry-After", Long.toString(retryAfterSeconds));
            response.getWriter().write("{\"error\": \"Too many requests. Please try again later.\"}");
            return;
        }

        filterChain.doFilter(request, response);
    }
}
