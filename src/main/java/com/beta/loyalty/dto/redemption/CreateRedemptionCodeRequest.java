package com.beta.loyalty.dto.redemption;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/** Customer picked a reward and confirmed they want to use it now. */
public record CreateRedemptionCodeRequest(
        @NotNull UUID rewardId
) {
}
