package com.beta.loyalty.security.ratelimit;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;

// Fixed-window counter backed by Redis: one atomic INCR (+ TTL on the first hit) per
// (key, window). Simple and cheap (one round trip); the tradeoff vs. a sliding window is that a
// caller can burst up to ~2x the limit right at a window boundary - acceptable here since this
// is abuse/brute-force protection, not precise metering.
@Component
@RequiredArgsConstructor
public class RateLimiter {
    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    private final RedisCounter counter;
    private final RateLimitMetrics metrics;

    public record Decision(boolean allowed, int limit, long remaining, long retryAfterSeconds) {}

    /**
     * Fails OPEN on Redis errors - a Redis outage degrades to "no rate limiting" rather than
     * taking the whole API down with it.
     */
    public Decision check(String key, int limit, long windowSeconds) {
        try {
            long now = Instant.now().getEpochSecond();
            long windowId = now / windowSeconds;
            long count = counter.increment("ratelimit:" + key + ":" + windowId, windowSeconds);

            long remaining = Math.max(0, limit - count);
            long retryAfter = windowSeconds - (now % windowSeconds);
            return new Decision(count <= limit, limit, remaining, retryAfter);
        } catch (Exception e) {
            metrics.failOpen();
            log.warn("Rate limiter unavailable, allowing request (fail-open): {}", e.getMessage());
            return new Decision(true, limit, limit, 0);
        }
    }
}
