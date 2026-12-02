package com.beta.loyalty.dto.customer;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateCustomerProfileRequest(
        @Size(max = 120) String displayName,
        // Same shape as /register: letters, digits and underscore only (no spaces/emoji/etc.).
        @Size(min = 3, max = 32)
        @Pattern(regexp = "^[a-zA-Z0-9_]+$", message = "Username may only contain letters, numbers, and underscores")
        String username,
        @Size(max = 40) String phone
) {}
