package com.beta.loyalty.dto.auth;

import java.util.UUID;

/** One business/venue a person can enter as staff (GET /api/v1/auth/staff-profiles). */
public record StaffProfileResponse(
        UUID staffUserId,
        UUID tenantId,
        UUID venueId,
        String venueName,
        String role   // STAFF | OWNER
) {
}
