package com.beta.loyalty.dto.auth;

import java.util.UUID;

// Client-convenience only ("which UI shell do I render") - NOT a security boundary. Every
// staff/owner endpoint independently re-checks role (@PreAuthorize) and tenant/venue (IDOR
// checks against the DB), regardless of what this returns.
public record AuthMeResponse(
        UUID userId,
        String role,       // CUSTOMER | STAFF | OWNER
        UUID tenantId,      // null for CUSTOMER
        UUID venueId,       // null for CUSTOMER and OWNER
        String email,
        String displayName  // customer name; for staff who joined with Google/Apple, their name
) {
}
