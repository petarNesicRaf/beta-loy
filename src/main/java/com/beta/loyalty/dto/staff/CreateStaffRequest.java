package com.beta.loyalty.dto.staff;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

// Creates a standalone staff account bound to exactly one venue in the caller's tenant.
// Role is always STAFF at creation time - promote to OWNER (if ever needed) via
// PUT /api/venue/staff/{id}/roles instead of accepting arbitrary roles here.
public record CreateStaffRequest(
        @NotBlank @Email @Size(max = 320) String email,
        @NotBlank @Size(min = 8, max = 100) String password,
        @NotNull UUID venueId
) {
}
