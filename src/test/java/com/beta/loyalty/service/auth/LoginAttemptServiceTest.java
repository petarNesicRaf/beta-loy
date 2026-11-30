package com.beta.loyalty.service.auth;

import com.beta.loyalty.exception.TooManyRequestsException;
import com.beta.loyalty.security.ratelimit.RateLimitMetrics;
import com.beta.loyalty.security.ratelimit.RateLimitProperties;
import com.beta.loyalty.security.ratelimit.RedisCounter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LoginAttemptServiceTest {

    private final Map<String, Long> store = new HashMap<>();
    private final RedisCounter counter = mock(RedisCounter.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final LoginAttemptService service;

    LoginAttemptServiceTest() {
        when(counter.increment(anyString(), anyLong()))
                .thenAnswer(inv -> store.merge(inv.<String>getArgument(0), 1L, Long::sum));
        when(counter.get(anyString())).thenAnswer(inv -> store.getOrDefault(inv.<String>getArgument(0), 0L));
        when(counter.ttlSeconds(anyString())).thenReturn(600L);
        doAnswer(inv -> store.remove(inv.<String>getArgument(0))).when(counter).delete(anyString());

        RateLimitProperties props = new RateLimitProperties(true, null, null, null, null, 0,
                new RateLimitProperties.LoginLockout(true, 3, 900));
        service = new LoginAttemptService(counter, props, new RateLimitMetrics(registry));
    }

    @Test
    void locksAfterMaxFailuresWithRetryAfter() {
        for (int i = 0; i < 3; i++) {
            service.assertNotLocked("user@example.com");
            service.recordFailure("user@example.com");
        }

        assertThatThrownBy(() -> service.assertNotLocked("user@example.com"))
                .isInstanceOfSatisfying(TooManyRequestsException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(600));
        assertThat(registry.counter("auth.login.locked", "component", "login_lockout").count()).isEqualTo(1.0);
    }

    @Test
    void identifierIsCaseAndWhitespaceInsensitive() {
        for (int i = 0; i < 3; i++) service.recordFailure("  User@Example.com ");

        assertThatThrownBy(() -> service.assertNotLocked("user@example.com"))
                .isInstanceOf(TooManyRequestsException.class);
    }

    @Test
    void otherAccountsAreUnaffected() {
        for (int i = 0; i < 3; i++) service.recordFailure("victim@example.com");

        assertThatCode(() -> service.assertNotLocked("someone-else@example.com")).doesNotThrowAnyException();
    }

    @Test
    void successResetsTheCounter() {
        service.recordFailure("user@example.com");
        service.recordFailure("user@example.com");
        service.reset("user@example.com");
        service.recordFailure("user@example.com");

        assertThatCode(() -> service.assertNotLocked("user@example.com")).doesNotThrowAnyException();
    }

    @Test
    void keysDoNotContainTheRawIdentifier() {
        service.recordFailure("secret@example.com");

        assertThat(store.keySet()).allSatisfy(k -> assertThat(k).startsWith("loginfail:").doesNotContain("secret"));
    }

    @Test
    void failsOpenWhenRedisIsDown() {
        when(counter.get(anyString())).thenThrow(new IllegalStateException("redis down"));
        when(counter.increment(anyString(), anyLong())).thenThrow(new IllegalStateException("redis down"));

        assertThatCode(() -> {
            service.assertNotLocked("user@example.com");
            service.recordFailure("user@example.com");
        }).doesNotThrowAnyException();
        assertThat(registry.counter("ratelimit.fail_open", "component", "login_lockout").count()).isEqualTo(2.0);
    }

    @Test
    void disabledLockoutNeverBlocks() {
        RateLimitProperties props = new RateLimitProperties(true, null, null, null, null, 0,
                new RateLimitProperties.LoginLockout(false, 1, 900));
        LoginAttemptService off = new LoginAttemptService(counter, props, new RateLimitMetrics(registry));

        for (int i = 0; i < 5; i++) off.recordFailure("user@example.com");

        assertThatCode(() -> off.assertNotLocked("user@example.com")).doesNotThrowAnyException();
    }
}
