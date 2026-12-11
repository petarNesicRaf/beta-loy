package com.beta.loyalty.dto.redemption;

import com.beta.loyalty.domain.enums.DecisionType;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record DecideRedemptionRequest(
        @NotNull DecisionType decision,
        @Size(max = 300) String reason // = RedemptionDecision.reason column
) {
}
