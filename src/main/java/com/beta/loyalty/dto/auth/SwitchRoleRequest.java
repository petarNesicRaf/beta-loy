package com.beta.loyalty.dto.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import java.util.UUID;

/** role = CUSTOMER or STAFF; staffUserId only when the person works for more than one business. */
public record SwitchRoleRequest(
        @NotBlank @Pattern(regexp = "(?i)CUSTOMER|STAFF") String role,
        UUID staffUserId
) {
}
