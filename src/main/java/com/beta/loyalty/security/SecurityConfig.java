package com.beta.loyalty.security;

import com.beta.loyalty.security.jwt.JwtAuthFilter;
import com.beta.loyalty.security.jwt.JwtProperties;
import com.beta.loyalty.security.jwt.JwtService;
import com.beta.loyalty.security.ratelimit.RateLimitFilter;
import com.beta.loyalty.security.ratelimit.RateLimitMetrics;
import com.beta.loyalty.security.ratelimit.RateLimitProperties;
import com.beta.loyalty.security.ratelimit.RateLimiter;
import jakarta.servlet.DispatcherType;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler;
import org.springframework.security.access.expression.method.MethodSecurityExpressionHandler;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableMethodSecurity
@EnableConfigurationProperties(RateLimitProperties.class)
public class SecurityConfig {
    @Bean
    public JwtService jwtService(JwtProperties props) {
        return new JwtService(props);
    }

    // OWNER inherits every permission STAFF has. Endpoints stay annotated with the narrowest
    // role (hasRole('STAFF')) and owners pass automatically - this hierarchy is what makes that work.
    // Beans are static: RoleHierarchy/MethodSecurityExpressionHandler must be available very early
    // in the context lifecycle (method-security AOP infra initializes before normal beans), and a
    // static @Bean method sidesteps the enclosing @Configuration class needing full initialization
    // first (see Spring Security's role-hierarchy + method-security docs).
    @Bean
    public static RoleHierarchy roleHierarchy() {
        return RoleHierarchyImpl.withDefaultRolePrefix()
                .role("OWNER").implies("STAFF")
                .build();
    }

    @Bean
    public static MethodSecurityExpressionHandler methodSecurityExpressionHandler(RoleHierarchy roleHierarchy) {
        DefaultMethodSecurityExpressionHandler handler = new DefaultMethodSecurityExpressionHandler();
        handler.setRoleHierarchy(roleHierarchy);
        return handler;
    }

    @Bean
    public JwtAuthFilter jwtAuthFilter(JwtService jwtService) {
        return new JwtAuthFilter(jwtService);
    }

    @Bean
    public RateLimitFilter rateLimitFilter(RateLimiter rateLimiter, RateLimitProperties props, RateLimitMetrics metrics) {
        return new RateLimitFilter(rateLimiter, props, metrics);
    }

    // A Filter @Bean is ALSO auto-registered in the servlet container's own filter chain, on top
    // of the SecurityFilterChain we add it to below. These two registrations switch that
    // duplicate off: the filters run exactly once, inside the security chain, where
    // ordering relative to the other security filters is actually controlled.
    @Bean
    public FilterRegistrationBean<JwtAuthFilter> jwtAuthFilterRegistration(JwtAuthFilter filter) {
        FilterRegistrationBean<JwtAuthFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<RateLimitFilter> rateLimitFilterRegistration(RateLimitFilter filter) {
        FilterRegistrationBean<RateLimitFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, JwtAuthFilter jwtAuthFilter, RateLimitFilter rateLimitFilter) throws Exception {
        return http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // A request with a bad/expired Bearer token → 401 (the app refreshes or logs in
                // again); with no token at all → 403 as before.
                .exceptionHandling(ex -> ex.authenticationEntryPoint((request, response, authException) -> {
                    int status = Boolean.TRUE.equals(request.getAttribute(
                            com.beta.loyalty.security.jwt.JwtAuthFilter.INVALID_TOKEN_ATTRIBUTE))
                            ? jakarta.servlet.http.HttpServletResponse.SC_UNAUTHORIZED
                            : jakarta.servlet.http.HttpServletResponse.SC_FORBIDDEN;
                    response.sendError(status, status == 401 ? "Invalid or expired token" : "Access Denied");
                }))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.FORWARD, DispatcherType.ERROR).permitAll()//za swagger
                        // Credential-verification endpoints only - /api/v1/auth/me is deliberately
                        // NOT here, it requires an authenticated principal (falls through to
                        // anyRequest().authenticated() below).
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/auth/register", "/api/v1/auth/login",
                                "/api/v1/auth/customer/login", "/api/v1/auth/staff/login",
                                "/api/v1/auth/google", "/api/v1/auth/apple", "/api/v1/auth/apple/callback",
                                "/api/v1/auth/refresh"
                        ).permitAll()
                        .requestMatchers("/api/v1/onboarding/**").hasRole("PLATFORM_ADMIN")
                        // Actuator: health stays open for probes, metrics (incl. rate-limit
                        // counters) and anything else is platform-admin only.
                        .requestMatchers("/actuator/health/**").permitAll()
                        .requestMatchers("/actuator/**").hasRole("PLATFORM_ADMIN")
                        .requestMatchers("/v3/api-docs/**").permitAll()
                        .requestMatchers("/swagger-ui.html").permitAll()
                        .requestMatchers("/swagger-ui/**").permitAll()
                        .requestMatchers("/webjars/**").permitAll()

                        .requestMatchers(HttpMethod.GET, "/api/v1/venues/**").permitAll()
                        // main app routes:
                        .requestMatchers("/api/v1/customer/**").hasRole("CUSTOMER")
                        // /api/staff/** and /api/venue/** are namespacing only, not the security boundary -
                        // the real gate is @PreAuthorize(hasRole('STAFF')/hasRole('OWNER')) on each endpoint,
                        // so both prefixes just require *some* authenticated principal here.
                        .requestMatchers("/api/staff/**", "/api/venue/**").authenticated()
                        .anyRequest().authenticated()
                )
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
                // After JwtAuthFilter so the SecurityContext is already populated (if a valid
                // token was presented) by the time RateLimitFilter picks a rate-limit key.
                .addFilterAfter(rateLimitFilter, JwtAuthFilter.class)
                .build();
    }
    @Bean
    public WebSecurityCustomizer webSecurityCustomizer() {
        return web -> web.ignoring().requestMatchers(
                "/v3/api-docs/**",
                "/swagger-ui/**",
                "/swagger-ui.html",
                "/webjars/**"
        );
    }



}
