package com.beta.loyalty.dto.reward;

import com.beta.loyalty.domain.enums.RewardTier;
import jakarta.validation.constraints.*;

import java.time.OffsetDateTime;

public record UpdateRewardRequest(

        // Partial update: every field is optional. A name, when sent, must not be blank.
        @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank")
        @Size(max = 160)
        String name,

        @Size(max = 1000)
        String description,

        @Min(1)
        Long pointsCost,

        OffsetDateTime validFrom,

        @Future
        OffsetDateTime validTo,

        @Min(0)
        Integer stock,

        @Min(1)
        Integer perCustomerLimitPerDay,

        RewardTier tier
) {
}
