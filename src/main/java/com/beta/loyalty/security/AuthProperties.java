package com.beta.loyalty.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

// Per-environment login configuration (see application-{staging,prod}.properties).
@ConfigurationProperties(prefix = "app.auth")
public record AuthProperties(
        // Customer email/password signup + login. Staff always log in with a password,
        // so this never affects them.
        boolean customerPasswordLoginEnabled,
        Google google,
        Apple apple
) {
    public AuthProperties {
        if (google == null) google = new Google(List.of());
        if (apple == null) apple = new Apple(List.of(), null, null);
    }

    // Accepted "aud" values of Google ID tokens: the Web client ID the mobile apps pass as
    // serverClientId (plus any other client IDs that should be able to log in).
    public record Google(List<String> clientIds) {
        public Google {
            clientIds = clientIds == null ? List.of() : List.copyOf(clientIds);
        }
    }

    // clientIds: accepted "aud" values of Apple identity tokens - the iOS bundle ID (native
    // Sign in with Apple) and the Services ID (web flow used on Android).
    // androidPackage / androidCallbackScheme: where POST /api/v1/auth/apple/callback hands the
    // web-flow result back to the Android app; callback is disabled while androidPackage is blank.
    public record Apple(List<String> clientIds, String androidPackage, String androidCallbackScheme) {
        public Apple {
            clientIds = clientIds == null ? List.of() : List.copyOf(clientIds);
        }
    }
}
