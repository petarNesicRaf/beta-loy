package com.beta.loyalty.security.ratelimit;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

// Micrometer counters (visible at /actuator/metrics/<name>, PLATFORM_ADMIN only). Tolerates a
// missing MeterRegistry so metrics being switched off never breaks request handling.
@Component
public class RateLimitMetrics {

    private final MeterRegistry registry;

    @Autowired
    public RateLimitMetrics(ObjectProvider<MeterRegistry> registry) {
        this(registry.getIfAvailable());
    }

    public RateLimitMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    /** A request was rejected with 429. */
    public void blocked(String tier) {
        count("ratelimit.blocked", "tier", tier);
    }

    /** Redis was unavailable and a request was let through unchecked. */
    public void failOpen() {
        count("ratelimit.fail_open", "component", "rate_limiter");
    }

    /** Redis was unavailable, so login lockout was skipped. */
    public void lockoutFailOpen() {
        count("ratelimit.fail_open", "component", "login_lockout");
    }

    /** A login was rejected because the account is temporarily locked. */
    public void loginLocked() {
        count("auth.login.locked", "component", "login_lockout");
    }

    /** A failed login attempt was counted against an account. */
    public void loginFailed() {
        count("auth.login.failed", "component", "login_lockout");
    }

    private void count(String name, String tagKey, String tagValue) {
        if (registry != null) {
            registry.counter(name, tagKey, tagValue).increment();
        }
    }
}
