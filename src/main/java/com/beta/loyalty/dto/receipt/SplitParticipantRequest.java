package com.beta.loyalty.dto.receipt;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.UUID;

public record SplitParticipantRequest(
        @NotNull
        UUID customerId,

        // Required (and must be in (0,1]) when the claim's shareType is CUSTOM; ignored for EQUAL.
        @DecimalMin(value = "0.0", inclusive = false)
        @DecimalMax(value = "1.0")
        BigDecimal shareValue
) {
}
