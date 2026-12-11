package com.beta.loyalty.dto.redemption;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record CreateRedemptionRequestDto(
        @NotNull UUID rewardId,
        @Size(max = 80) String idempotencyKey,
        @Size(max = 500) String customerNote
) {
}
