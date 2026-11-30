package com.beta.loyalty.security.ratelimit;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

// Thin wrapper over the few Redis counter primitives rate limiting and login lockout need.
// Every method lets Redis errors propagate - each caller decides its own failure policy
// (both current callers fail open).
@Component
@RequiredArgsConstructor
public class RedisCounter {

    // INCR + EXPIRE-on-first-hit as ONE atomic step. Done as two separate calls, a crash/timeout
    // between them leaves a counter with no TTL, i.e. a key that blocks its caller forever.
    private static final DefaultRedisScript<Long> INCREMENT_WITH_TTL = new DefaultRedisScript<>(
            "local c = redis.call('INCR', KEYS[1]) "
                    + "if c == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end "
                    + "return c",
            Long.class);

    private final StringRedisTemplate redis;

    /** Increments the counter, starting its TTL on the first hit. Returns the new value. */
    public long increment(String key, long ttlSeconds) {
        Long value = redis.execute(INCREMENT_WITH_TTL, List.of(key), String.valueOf(ttlSeconds));
        return value == null ? 0 : value;
    }

    /** Current value, 0 when the key does not exist. */
    public long get(String key) {
        String value = redis.opsForValue().get(key);
        return value == null ? 0 : Long.parseLong(value);
    }

    /** Remaining TTL in seconds, 0 when the key does not exist or has no expiry. */
    public long ttlSeconds(String key) {
        Long ttl = redis.getExpire(key, TimeUnit.SECONDS);
        return ttl == null || ttl < 0 ? 0 : ttl;
    }

    public void expire(String key, long ttlSeconds) {
        redis.expire(key, Duration.ofSeconds(ttlSeconds));
    }

    public void delete(String key) {
        redis.delete(key);
    }
}
