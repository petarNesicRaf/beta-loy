package com.beta.loyalty.security.ratelimit;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RateLimiterTest {

    private final RedisCounter counter = mock(RedisCounter.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final RateLimiter limiter = new RateLimiter(counter, new RateLimitMetrics(registry));

    @Test
    void allowsUpToLimitThenBlocks() {
        Map<String, Long> store = new HashMap<>();
        when(counter.increment(anyString(), anyLong()))
                .thenAnswer(inv -> store.merge(inv.<String>getArgument(0), 1L, Long::sum));

        for (int i = 1; i <= 3; i++) {
            RateLimiter.Decision d = limiter.check("api:user:1", 3, 60);
            assertThat(d.allowed()).as("request %d", i).isTrue();
            assertThat(d.remaining()).isEqualTo(3 - i);
        }

        RateLimiter.Decision blocked = limiter.check("api:user:1", 3, 60);
        assertThat(blocked.allowed()).isFalse();
        assertThat(blocked.remaining()).isZero();
        assertThat(blocked.retryAfterSeconds()).isBetween(1L, 60L);
    }

    @Test
    void keysAreCountedIndependently() {
        Map<String, Long> store = new HashMap<>();
        when(counter.increment(anyString(), anyLong()))
                .thenAnswer(inv -> store.merge(inv.<String>getArgument(0), 1L, Long::sum));

        assertThat(limiter.check("api:user:1", 1, 60).allowed()).isTrue();
        assertThat(limiter.check("api:user:1", 1, 60).allowed()).isFalse();
        assertThat(limiter.check("api:user:2", 1, 60).allowed()).isTrue();
    }

    @Test
    void failsOpenWhenRedisIsDownAndRecordsIt() {
        when(counter.increment(anyString(), anyLong())).thenThrow(new IllegalStateException("redis down"));

        RateLimiter.Decision d = limiter.check("api:user:1", 5, 60);

        assertThat(d.allowed()).isTrue();
        assertThat(registry.counter("ratelimit.fail_open", "component", "rate_limiter").count()).isEqualTo(1.0);
    }
}
