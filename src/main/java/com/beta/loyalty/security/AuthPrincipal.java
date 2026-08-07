package com.beta.loyalty.security;

import java.util.UUID;

public record AuthPrincipal(
        UUID userId,
        UserType userType,
        UUID tenantId, //null for customer
        UUID venueId   //null for customer and owner; the single venue a rank-and-file staff member is bound to
) {
}
