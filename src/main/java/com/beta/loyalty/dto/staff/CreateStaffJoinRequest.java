package com.beta.loyalty.dto.staff;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** "Radim u lokalu": the venue's join code, as the owner gave it. */
public record CreateStaffJoinRequest(
        @NotBlank @Size(max = 30) String joinCode
) {
}
