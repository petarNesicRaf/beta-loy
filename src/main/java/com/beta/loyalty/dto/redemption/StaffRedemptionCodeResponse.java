package com.beta.loyalty.dto.redemption;

import com.beta.loyalty.domain.enums.RedemptionStatus;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * What the staff scanner shows after a scan (preview) and after "Potvrdi"/"Odbij" (result): who
 * the customer is, which reward, its cost, the customer's balance now and after, whether it can be
 * confirmed, and a Serbian message explaining the situation (e.g. not enough points).
 */
public record StaffRedemptionCodeResponse(
        UUID id,
        String code,
        RedemptionStatus status,
        UUID customerId,
        String customerName,
        String customerUsername,
        UUID rewardId,
        String rewardName,
        long pointsCost,
        long currentBalance,
        long balanceAfter,
        boolean canConfirm,
        String message,
        OffsetDateTime expiresAt
) {
}
