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
        long refreshExpiresInSeconds,
        // Roles this person can switch to with POST /api/v1/auth/switch-role, e.g.
        // ["CUSTOMER","STAFF"] for someone who works at a venue and also collects points.
        List<String> availableRoles
) {
}
