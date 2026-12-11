package com.beta.loyalty.security.jwt;

import com.beta.loyalty.observability.RequestLoggingFilter;
import com.beta.loyalty.security.AuthPrincipal;
import com.beta.loyalty.security.UserType;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

public class JwtAuthFilter extends OncePerRequestFilter {
    private final JwtService jwtService;

    public JwtAuthFilter(JwtService jwtService) {
        this.jwtService = jwtService;
    }


    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);

        if (header == null || !header.startsWith("Bearer ")) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = header.substring("Bearer ".length()).trim();

        try {
            Claims claims = jwtService.parseAndValidate(token);

            String sub = claims.getSubject();
            String typ = claims.get("typ", String.class);

            @SuppressWarnings("unchecked")
            List<String> roles = claims.get("roles", List.class);

            String tenantIdStr = claims.get("tenantId", String.class);
            String venueIdStr = claims.get("venueId", String.class);

            AuthPrincipal principal = new AuthPrincipal(
                    UUID.fromString(sub),
                    UserType.valueOf(typ),
                    tenantIdStr == null ? null : UUID.fromString(tenantIdStr),
                    venueIdStr == null ? null : UUID.fromString(venueIdStr)
            );

            var authorities = roles.stream().map(SimpleGrantedAuthority::new).toList();
            var authentication = new UsernamePasswordAuthenticationToken(principal, null, authorities);

            SecurityContextHolder.getContext().setAuthentication(authentication);
            // Tag every log line of the rest of this request with who is calling; the outermost
            // RequestLoggingFilter clears these once the request completes.
            MDC.put(RequestLoggingFilter.MDC_USER_ID, principal.userId().toString());
            MDC.put(RequestLoggingFilter.MDC_USER_TYPE, principal.userType().name());
            if (principal.tenantId() != null) {
                MDC.put(RequestLoggingFilter.MDC_TENANT_ID, principal.tenantId().toString());
            }
        } catch (Exception e) {
            // Bad/expired token: continue unauthenticated instead of answering here. Public
            // endpoints (/auth/refresh, /auth/login...) then still work even if the app sends its
            // old token along; protected ones get 401 from SecurityConfig's entry point, which
            // looks at this attribute. Errors further down the chain are no longer turned into 401.
            SecurityContextHolder.clearContext();
            request.setAttribute(INVALID_TOKEN_ATTRIBUTE, Boolean.TRUE);
        }
        filterChain.doFilter(request, response);
    }

    /** Set on the request when a Bearer token was sent but could not be validated. */
    public static final String INVALID_TOKEN_ATTRIBUTE = "loyalty.invalidBearerToken";

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith("/v3/api-docs")
                || path.startsWith("/swagger-ui")
                || path.equals("/swagger-ui.html")
                || path.startsWith("/swagger");
    }

}

