package com.beta.loyalty.dto.receipt;

import com.beta.loyalty.domain.ReceiptClaim;
import com.beta.loyalty.domain.enums.ReceiptClaimStatus;

import java.util.List;
import java.util.UUID;

public record ReceiptClaimSplitResponse(
        UUID receiptId,
        UUID claimId,
        ReceiptClaimStatus status,
        long calculatedPointsTotal,
        List<ReceiptClaimAllocationResponse> allocations
) {
    public static ReceiptClaimSplitResponse from(ReceiptClaim claim) {
        return new ReceiptClaimSplitResponse(
                claim.getReceipt().getId(),
                claim.getId(),
                claim.getStatus(),
                claim.getCalculatedPointsTotal(),
                claim.getAllocations().stream().map(ReceiptClaimAllocationResponse::from).toList()
        );
    }
}
