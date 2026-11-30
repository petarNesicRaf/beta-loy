package com.beta.loyalty.security.ratelimit;

import com.beta.loyalty.security.AuthPrincipal;
import com.beta.loyalty.security.UserType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// Drives the real RateLimiter + RateLimitFilter against an in-memory stand-in for Redis.
class RateLimitFilterTest {

    private final Map<String, Long> store = new HashMap<>();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private RateLimitFilter filter(RateLimitProperties props) {
        RedisCounter counter = mock(RedisCounter.class);
        when(counter.increment(anyString(), anyLong()))
                .thenAnswer(inv -> store.merge(inv.<String>getArgument(0), 1L, Long::sum));
        RateLimitMetrics metrics = new RateLimitMetrics(registry);
        return new RateLimitFilter(new RateLimiter(counter, metrics), props, metrics);
    }

    private RateLimitProperties props(int authLimit, int strictLimit, int apiLimit, int hops) {
        return new RateLimitProperties(true,
                new RateLimitProperties.Bucket(authLimit, 60),
                new RateLimitProperties.Bucket(strictLimit, 60),
                new RateLimitProperties.Bucket(apiLimit, 60),
                null, hops, null);
    }

    private MockHttpServletResponse call(RateLimitFilter filter, String method, String path, String ip) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr(ip);
        return call(filter, request);
    }

    private MockHttpServletResponse call(RateLimitFilter filter, MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    private void authenticateAs(UUID userId) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new AuthPrincipal(userId, UserType.CUSTOMER, null, null), null,
                List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
    }

    @Test
    void eleventhLoginInAMinuteGets429WithRetryAfter() throws Exception {
        RateLimitFilter filter = filter(props(10, 20, 120, 0));

        for (int i = 0; i < 10; i++) {
            assertThat(call(filter, "POST", "/api/v1/auth/login", "1.2.3.4").getStatus()).isEqualTo(200);
        }
        MockHttpServletResponse blocked = call(filter, "POST", "/api/v1/auth/login", "1.2.3.4");

        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(Long.parseLong(blocked.getHeader("Retry-After"))).isBetween(1L, 60L);
        assertThat(blocked.getHeader("X-RateLimit-Remaining")).isEqualTo("0");
        assertThat(blocked.getContentAsString()).contains("\"status\":429").contains("Too many requests");
        assertThat(registry.counter("ratelimit.blocked", "tier", "auth").count()).isEqualTo(1.0);
    }

    @Test
    void allowedResponsesCarryRateLimitHeaders() throws Exception {
        RateLimitFilter filter = filter(props(10, 20, 120, 0));

        MockHttpServletResponse response = call(filter, "GET", "/api/v1/venues", "1.2.3.4");

        assertThat(response.getHeader("X-RateLimit-Limit")).isEqualTo("120");
        assertThat(response.getHeader("X-RateLimit-Remaining")).isEqualTo("119");
    }

    @Test
    void differentIpsHaveSeparateBudgets() throws Exception {
        RateLimitFilter filter = filter(props(1, 20, 120, 0));

        assertThat(call(filter, "POST", "/api/v1/auth/login", "1.1.1.1").getStatus()).isEqualTo(200);
        assertThat(call(filter, "POST", "/api/v1/auth/login", "1.1.1.1").getStatus()).isEqualTo(429);
        assertThat(call(filter, "POST", "/api/v1/auth/login", "2.2.2.2").getStatus()).isEqualTo(200);
    }

    @Test
    void authenticatedRequestsAreKeyedByUserNotIp() throws Exception {
        RateLimitFilter filter = filter(props(10, 20, 2, 0));
        UUID user = UUID.randomUUID();
        authenticateAs(user);

        // Same user, different IPs: still one shared budget.
        assertThat(call(filter, "GET", "/api/v1/customer/points", "1.1.1.1").getStatus()).isEqualTo(200);
        assertThat(call(filter, "GET", "/api/v1/customer/points", "2.2.2.2").getStatus()).isEqualTo(200);
        assertThat(call(filter, "GET", "/api/v1/customer/points", "3.3.3.3").getStatus()).isEqualTo(429);

        // A different user is unaffected.
        authenticateAs(UUID.randomUUID());
        assertThat(call(filter, "GET", "/api/v1/customer/points", "1.1.1.1").getStatus()).isEqualTo(200);
    }

    @Test
    void authMeIsNotHeldToTheLoginBudget() throws Exception {
        RateLimitFilter filter = filter(props(1, 20, 120, 0));
        authenticateAs(UUID.randomUUID());

        for (int i = 0; i < 5; i++) {
            assertThat(call(filter, "GET", "/api/v1/auth/me", "1.1.1.1").getStatus()).isEqualTo(200);
        }
    }

    @Test
    void expensiveWritesUseStrictBudgetButReadsDoNot() throws Exception {
        RateLimitFilter filter = filter(props(10, 1, 120, 0));
        authenticateAs(UUID.randomUUID());

        assertThat(call(filter, "POST", "/api/v1/customer/receipts/claim", "1.1.1.1").getStatus()).isEqualTo(200);
        assertThat(call(filter, "POST", "/api/v1/customer/receipts/claim", "1.1.1.1").getStatus()).isEqualTo(429);
        assertThat(call(filter, "POST", "/api/v1/customer/receipts/claim/split", "1.1.1.1").getStatus()).isEqualTo(429);

        // GET on the same tree is ordinary "api" traffic.
        assertThat(call(filter, "GET", "/api/v1/customer/receipts/splits/pending", "1.1.1.1").getStatus()).isEqualTo(200);
    }

    @Test
    void forwardedForIsIgnoredWhenNoProxyIsTrusted() throws Exception {
        RateLimitFilter filter = filter(props(1, 20, 120, 0));

        for (int i = 0; i < 3; i++) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
            request.setRemoteAddr("9.9.9.9");
            request.addHeader("X-Forwarded-For", "10.0.0." + i); // attacker rotating a fake value
            int expected = i == 0 ? 200 : 429;
            assertThat(call(filter, request).getStatus()).isEqualTo(expected);
        }
    }

    @Test
    void trustedProxyHopsPicksTheEntryTheProxyAppended() throws Exception {
        RateLimitFilter filter = filter(props(1, 20, 120, 1));

        // Client sends a forged leading entry; the single trusted proxy appends the real peer.
        MockHttpServletRequest first = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        first.setRemoteAddr("172.16.0.1");
        first.addHeader("X-Forwarded-For", "6.6.6.6, 203.0.113.7");
        MockHttpServletRequest second = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        second.setRemoteAddr("172.16.0.1");
        second.addHeader("X-Forwarded-For", "7.7.7.7, 203.0.113.7");

        assertThat(call(filter, first).getStatus()).isEqualTo(200);
        assertThat(call(filter, second).getStatus()).as("same real client despite a different forged prefix")
                .isEqualTo(429);
        assertThat(filter.clientIp(first)).isEqualTo("203.0.113.7");
    }

    @Test
    void nonApiPathsAndDisabledFilterArePassedThrough() throws Exception {
        RateLimitFilter filter = filter(props(1, 1, 1, 0));
        for (int i = 0; i < 3; i++) {
            assertThat(call(filter, "GET", "/swagger-ui/index.html", "1.1.1.1").getStatus()).isEqualTo(200);
        }

        RateLimitProperties off = new RateLimitProperties(false, null, null,
                new RateLimitProperties.Bucket(1, 60), null, 0, null);
        RateLimitFilter disabled = filter(off);
        for (int i = 0; i < 3; i++) {
            assertThat(call(disabled, "GET", "/api/v1/venues", "1.1.1.1").getStatus()).isEqualTo(200);
        }
    }

    @Test
    void unconfiguredPropertiesFallBackToDefaults() {
        RateLimitProperties defaults = new RateLimitProperties(true, null, null, null, null, 0, null);

        assertThat(defaults.auth().limit()).isEqualTo(10);
        assertThat(defaults.strict().limit()).isEqualTo(20);
        assertThat(defaults.api().limit()).isEqualTo(120);
        assertThat(defaults.strictPaths()).isNotEmpty();
        assertThat(defaults.loginLockout().maxFailures()).isEqualTo(5);
    }
}
