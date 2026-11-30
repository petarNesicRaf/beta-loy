package com.beta.loyalty.security.ratelimit;

import com.beta.loyalty.security.CurrentUser;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Set;

// Runs AFTER JwtAuthFilter in the chain (see SecurityConfig), so an authenticated caller is
// already identified by the time this decides a key - authenticated requests are throttled
// per-user, unauthenticated ones (chiefly the /auth/** login/register/refresh endpoints) per-IP.
// Three tiers, see RateLimitProperties: "auth" (tightest - brute force/credential stuffing
// target), "strict" (expensive writes) and "api" (everything else under /api/**).
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private final RateLimiter rateLimiter;
    private final RateLimitProperties props;
    private final RateLimitMetrics metrics;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    public RateLimitFilter(RateLimiter rateLimiter, RateLimitProperties props, RateLimitMetrics metrics) {
        this.rateLimiter = rateLimiter;
        this.props = props;
        this.metrics = metrics;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {

        String tier = tierFor(request);
        RateLimitProperties.Bucket bucket = switch (tier) {
            case "auth" -> props.auth();
            case "strict" -> props.strict();
            default -> props.api();
        };

        String key = tier + ":" + identity(request);
        RateLimiter.Decision decision = rateLimiter.check(key, bucket.limit(), bucket.windowSeconds());

        response.setHeader("X-RateLimit-Limit", String.valueOf(decision.limit()));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(decision.remaining()));

        if (!decision.allowed()) {
            metrics.blocked(tier);
            log.warn("Rate limit exceeded tier={} key={} method={} path={}",
                    tier, key, request.getMethod(), request.getRequestURI());

            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setHeader("Retry-After", String.valueOf(decision.retryAfterSeconds()));
            // Same shape as GlobalExceptionHandler.ApiError. Built by hand - every value is a
            // constant or a number/timestamp, so there is nothing to escape.
            response.getWriter().write("{\"error\":\"Too many requests, slow down\",\"status\":429,\"timestamp\":\""
                    + OffsetDateTime.now() + "\"}");
            return;
        }

        chain.doFilter(request, response);
    }

    // Login/register/refresh are all POST. Reads under /api/v1/auth (GET /me) are ordinary
    // authenticated traffic that a client may call on every screen load, so they must not
    // share the tight brute-force budget.
    private String tierFor(HttpServletRequest request) {
        String path = request.getRequestURI();
        boolean safe = SAFE_METHODS.contains(request.getMethod());

        if (!safe && path.startsWith("/api/v1/auth/")) return "auth";
        if (!safe && props.strictPaths().stream().anyMatch(p -> pathMatcher.match(p, path))) return "strict";
        return "api";
    }

    // Authenticated requests are keyed by user id (SecurityContext is already populated by
    // JwtAuthFilter at this point, if a valid token was presented) so one abusive user can't
    // dodge the limit by rotating IPs; anonymous requests (auth endpoints, public GETs) fall
    // back to the client IP.
    private String identity(HttpServletRequest request) {
        return CurrentUser.principal()
                .map(p -> "user:" + p.userId())
                .orElseGet(() -> "ip:" + clientIp(request));
    }

    // X-Forwarded-For is client-controlled: every proxy APPENDS the address it saw, but anything
    // the client sent itself stays at the front. So with N trusted proxies only the Nth entry
    // from the right is trustworthy, and with none the header must be ignored outright -
    // otherwise sending a fresh random value per request would dodge the IP limit entirely.
    String clientIp(HttpServletRequest request) {
        int hops = props.trustedProxyHops();
        if (hops > 0) {
            String header = request.getHeader("X-Forwarded-For");
            if (header != null && !header.isBlank()) {
                String[] parts = header.split(",");
                int index = parts.length - hops;
                if (index >= 0) {
                    String candidate = parts[index].trim();
                    if (!candidate.isEmpty()) return candidate;
                }
            }
        }
        return request.getRemoteAddr();
    }

    // Only the API is throttled: swagger, static assets, the websocket handshake and actuator
    // are not, and the master switch turns the whole filter into a no-op.
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !props.enabled() || !request.getRequestURI().startsWith("/api/");
    }
}
