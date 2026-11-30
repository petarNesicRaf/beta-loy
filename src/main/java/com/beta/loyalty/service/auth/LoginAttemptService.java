package com.beta.loyalty.service.auth;

import com.beta.loyalty.exception.TooManyRequestsException;
import com.beta.loyalty.security.ratelimit.RateLimitMetrics;
import com.beta.loyalty.security.ratelimit.RateLimitProperties;
import com.beta.loyalty.security.ratelimit.RedisCounter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

// Per-ACCOUNT brute-force protection: after maxFailures failed logins for an identifier, further
// attempts are refused (429) for lockSeconds - even with the correct password - so guesses
// spread across many IPs still add up against one account. Failures are counted for identifiers
// that don't exist too, so the response never reveals whether an account exists.
//
// Tradeoff: anyone who knows an identifier can lock that account out for lockSeconds by failing
// on purpose. Accepted here (the lock is short and self-expiring) versus leaving accounts open
// to a distributed guessing attack.
//
// Fails OPEN on Redis errors, same policy as RateLimiter.
@Service
public class LoginAttemptService {
    private static final Logger log = LoggerFactory.getLogger(LoginAttemptService.class);

    private final RedisCounter counter;
    private final RateLimitProperties.LoginLockout config;
    private final RateLimitMetrics metrics;

    public LoginAttemptService(RedisCounter counter, RateLimitProperties props, RateLimitMetrics metrics) {
        this.counter = counter;
        this.config = props.loginLockout();
        this.metrics = metrics;
    }

    /** Throws TooManyRequestsException if this identifier is currently locked. */
    public void assertNotLocked(String identifier) {
        if (!config.enabled()) return;
        try {
            String key = key(identifier);
            if (counter.get(key) >= config.maxFailures()) {
                metrics.loginLocked();
                throw new TooManyRequestsException(
                        "Too many failed login attempts, try again later",
                        Math.max(1, counter.ttlSeconds(key)));
            }
        } catch (TooManyRequestsException e) {
            throw e;
        } catch (Exception e) {
            metrics.lockoutFailOpen();
            log.warn("Login lockout unavailable, skipping check (fail-open): {}", e.getMessage());
        }
    }

    public void recordFailure(String identifier) {
        if (!config.enabled()) return;
        try {
            String key = key(identifier);
            long failures = counter.increment(key, config.lockSeconds());
            metrics.loginFailed();
            // The failure that trips the lock restarts the clock, so the lock lasts a full
            // lockSeconds from the last guess rather than from the first one.
            if (failures == config.maxFailures()) {
                counter.expire(key, config.lockSeconds());
                log.warn("Account temporarily locked after {} failed logins ({})", failures, key);
            }
        } catch (Exception e) {
            metrics.lockoutFailOpen();
            log.warn("Login lockout unavailable, failure not counted (fail-open): {}", e.getMessage());
        }
    }

    public void reset(String identifier) {
        if (!config.enabled()) return;
        try {
            counter.delete(key(identifier));
        } catch (Exception e) {
            log.warn("Login lockout unavailable, counter not reset: {}", e.getMessage());
        }
    }

    // Hashed so raw emails/phone numbers never sit in Redis keys or logs, and case/whitespace
    // variants of one identifier share a counter.
    private static String key(String identifier) {
        String normalized = identifier == null ? "" : identifier.trim().toLowerCase(Locale.ROOT);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8));
            return "loginfail:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
