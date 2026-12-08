package com.beta.loyalty.dto.redemption;

import com.beta.loyalty.domain.RedemptionRequest;
import com.beta.loyalty.domain.enums.RedemptionStatus;
import com.beta.loyalty.service.redemption.RedemptionCodeGenerator;
import com.beta.loyalty.service.redemption.RedemptionCodeMessages;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * What the customer's QR screen shows: the 6-digit code, the QR payload to render, the reward and
 * its cost, the expiry (count down from expiresAt against serverTime, so a wrong phone clock does
 * not matter) and the live status: PENDING = "čeka se konobar", APPROVED/FULFILLED = "potvrđeno",
 * REJECTED = "odbijeno", EXPIRED = "isteklo". message is the Serbian text to show for the status.
 */
public record RedemptionCodeResponse(
        UUID id,
        UUID venueId,
        UUID rewardId,
        String rewardName,
        long pointsCost,
        String code,
        String qrPayload,
        RedemptionStatus status,
        String message,
        String rejectReason,
        OffsetDateTime requestedAt,
        OffsetDateTime expiresAt,
        OffsetDateTime serverTime,
        boolean canCreateNew
) {
    public static RedemptionCodeResponse from(RedemptionRequest rr, OffsetDateTime now) {
        RedemptionStatus status = rr.effectiveStatus(now);
        return new RedemptionCodeResponse(
                rr.getId(),
                rr.getVenue().getId(),
                rr.getReward().getId(),
                rr.getReward().getName(),
                rr.getPointsCostSnapshot(),
                rr.getCode(),
                RedemptionCodeGenerator.qrPayload(rr.getCode()),
                status,
                RedemptionCodeMessages.forCustomer(status),
                status == RedemptionStatus.REJECTED ? RedemptionCodeMessages.rejectReasonForCustomer(rr) : null,
                rr.getRequestedAt(),
                rr.getExpiresAt(),
                now,
                status != RedemptionStatus.PENDING
        );
    }
}
