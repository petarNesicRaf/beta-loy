package com.beta.loyalty.dto.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

// Open, unauthenticated customer self-signup. This is the ONLY way to reach this endpoint's
// logic - there is no roles/tenant/venue field anywhere on this request, so it is structurally
// impossible for /register to produce anything but a ROLE_CUSTOMER account. Staff accounts are
// provisioned exclusively by an owner via POST /api/venue/staff.
public record RegisterRequest(
        @NotBlank @Email @Size(max = 320) String email,
        @NotBlank @Size(min = 3, max = 32)
        @Pattern(regexp = "^[a-zA-Z0-9_]+$", message = "Username may only contain letters, numbers, and underscores")
        String username,
        @NotBlank @Size(min = 8, max = 100) String password
) {
}
