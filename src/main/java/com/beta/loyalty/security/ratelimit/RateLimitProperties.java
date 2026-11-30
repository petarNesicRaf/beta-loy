package com.beta.loyalty.security.ratelimit;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.util.List;

// Three tiers, see RateLimitFilter for how a request picks one:
//  - "auth":   unauthenticated login/register/refresh - the brute-force / credential-stuffing
//              target, so the tightest.
//  - "strict": expensive or abuse-prone writes (receipt claims, redemptions, image uploads).
//  - "api":    everything else under /api/**.
// Anything left unconfigured falls back to the defaults below; a present-but-invalid value
// (limit < 1, ...) fails startup instead of surfacing on the first request.
@Validated
@ConfigurationProperties(prefix = "app.ratelimit")
public record RateLimitProperties(
        @DefaultValue("true") boolean enabled,
        @Valid Bucket auth,
        @Valid Bucket strict,
        @Valid Bucket api,
        // Ant-style patterns; only non-GET requests matching one of them use the "strict" tier.
        List<String> strictPaths,
        // How many trusted reverse proxies sit in front of the app (each appends one entry to
        // X-Forwarded-For). 0 = no proxy: the header is ignored entirely, because a client can
        // put anything in it. Never set this higher than the real number of proxies.
        @DefaultValue("0") @Min(0) int trustedProxyHops,
        @Valid LoginLockout loginLockout
) {
    public RateLimitProperties {
        if (auth == null) auth = new Bucket(10, 60);
        if (strict == null) strict = new Bucket(20, 60);
        if (api == null) api = new Bucket(120, 60);
        if (strictPaths == null || strictPaths.isEmpty()) {
            strictPaths = List.of(
                    "/api/v1/customer/receipts/claim/**",
                    "/api/v1/customer/receipts/splits/*/accept",
                    "/api/v1/customer/redemptions/**",
                    "/api/staff/redemptions/**",
                    "/api/venue/venues/*/image",
                    "/api/venue/rewards/*/image");
        }
        if (loginLockout == null) loginLockout = new LoginLockout(true, 5, 900);
    }

    public record Bucket(
            @Min(1) int limit,
            @Min(1) long windowSeconds
    ) {}

    // Per-account brute-force protection (independent of the per-IP "auth" tier above, which
    // an attacker spreading guesses over many IPs walks straight past).
    public record LoginLockout(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("5") @Min(1) int maxFailures,
            @DefaultValue("900") @Min(1) long lockSeconds
    ) {}
}
