package com.beta.loyalty.dto.receipt;

import com.beta.loyalty.domain.ReceiptClaimAllocation;
import com.beta.loyalty.domain.enums.AllocationStatus;
import com.beta.loyalty.domain.enums.ShareType;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record ReceiptClaimAllocationResponse(
        UUID allocationId,
        UUID claimId,
        UUID venueId,
        String venueName,
        UUID recipientCustomerId,
        String recipientUsername,
        ShareType shareType,
        BigDecimal shareValue,
        long allocatedPoints,
        AllocationStatus status,
        OffsetDateTime respondedAt
) {
    public static ReceiptClaimAllocationResponse from(ReceiptClaimAllocation a) {
        return new ReceiptClaimAllocationResponse(
                a.getId(),
                a.getReceiptClaim().getId(),
                a.getReceiptClaim().getVenue().getId(),
                a.getReceiptClaim().getVenue().getName(),
                a.getRecipientCustomer().getId(),
                a.getRecipientCustomer().getUsername(),
                a.getShareType(),
                a.getShareValue(),
                a.getAllocatedPoints(),
                a.getStatus(),
                a.getRespondedAt()
        );
    }
}
