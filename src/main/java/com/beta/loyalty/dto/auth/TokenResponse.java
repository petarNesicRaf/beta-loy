package com.beta.loyalty.dto.auth;

import java.util.List;
import java.util.UUID;

public record TokenResponse(
        String accessToken,
        String tokenType,
        long expiresInSeconds,
        UUID userId,
        String userType,
        UUID tenantId,
        UUID venueId,
        List<String> roles,
        String refreshToken,
        long refreshExpiresInSeconds
) {
}
