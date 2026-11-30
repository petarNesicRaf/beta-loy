package com.beta.loyalty.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

// Outermost filter (see ObservabilityConfig): every request - including ones the security chain
// or the rate limiter rejects - gets a correlation id that is
//   * put in the SLF4J MDC, so EVERY log line written while handling it carries "requestId"
//     (and, once JwtAuthFilter has authenticated the caller, "userId"/"userType"/"tenantId"),
//   * echoed back in the X-Request-Id response header, so a client can quote it in a bug report,
//   * summarised in one access-log line when the request finishes.
public class RequestLoggingFilter extends OncePerRequestFilter {

    public static final String REQUEST_ID_HEADER = "X-Request-Id";
    public static final String MDC_REQUEST_ID = "requestId";
    public static final String MDC_USER_ID = "userId";
    public static final String MDC_USER_TYPE = "userType";
    public static final String MDC_TENANT_ID = "tenantId";
    private static final List<String> MDC_KEYS = List.of(MDC_REQUEST_ID, MDC_USER_ID, MDC_USER_TYPE, MDC_TENANT_ID);

    private static final Logger log = LoggerFactory.getLogger(RequestLoggingFilter.class);

    // A client-supplied id is only honoured if it is a plain token: it ends up in logs, so
    // anything with newlines/control characters (log injection) or absurd length is replaced.
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9._-]{8,64}");

    private static final List<String> QUIET_PREFIXES =
            List.of("/actuator", "/swagger", "/v3/api-docs", "/webjars");

    private final ObservabilityProperties props;

    public RequestLoggingFilter(ObservabilityProperties props) {
        this.props = props;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {

        String requestId = resolveRequestId(request);
        MDC.put(MDC_REQUEST_ID, requestId);
        response.setHeader(REQUEST_ID_HEADER, requestId);

        long startNanos = System.nanoTime();
        boolean failed = false;
        try {
            chain.doFilter(request, response);
        } catch (ServletException | IOException | RuntimeException e) {
            failed = true;
            throw e;
        } finally {
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
            // Read the user out of the MDC before clearing it: JwtAuthFilter runs deeper in the
            // chain on this same thread and sets it there (the SecurityContext itself is already
            // cleared by the time control returns here).
            logCompleted(request, response, failed, durationMs);
            MDC_KEYS.forEach(MDC::remove);
        }
    }

    private void logCompleted(HttpServletRequest request, HttpServletResponse response, boolean failed, long durationMs) {
        if (!props.requestLogging() || isQuiet(request.getRequestURI())) return;

        int status = failed ? 500 : response.getStatus();
        String userId = MDC.get(MDC_USER_ID);
        // Path only, never the query string: it can carry tokens or personal data.
        String path = request.getRequestURI();

        if (status >= 500) {
            log.error("http request method={} path={} status={} durationMs={} userId={}",
                    request.getMethod(), path, status, durationMs, userId);
        } else if (durationMs >= props.slowRequestMs()) {
            log.warn("http request SLOW method={} path={} status={} durationMs={} userId={}",
                    request.getMethod(), path, status, durationMs, userId);
        } else {
            log.info("http request method={} path={} status={} durationMs={} userId={}",
                    request.getMethod(), path, status, durationMs, userId);
        }
    }

    private static boolean isQuiet(String path) {
        return QUIET_PREFIXES.stream().anyMatch(path::startsWith);
    }

    private static String resolveRequestId(HttpServletRequest request) {
        String incoming = request.getHeader(REQUEST_ID_HEADER);
        if (incoming != null && SAFE_ID.matcher(incoming).matches()) return incoming;
        return UUID.randomUUID().toString();
    }
}
