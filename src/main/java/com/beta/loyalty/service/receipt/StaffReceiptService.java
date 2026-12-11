package com.beta.loyalty.service.receipt;

import com.beta.loyalty.domain.Receipt;
import com.beta.loyalty.domain.enums.ReceiptStatus;
import com.beta.loyalty.dto.receipt.ReceiptResponse;
import com.beta.loyalty.exception.ConflictException;
import com.beta.loyalty.exception.ForbiddenException;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.repository.receipt.ReceiptRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class StaffReceiptService {

    private final ReceiptRepository receiptRepository;
    private final VenueStaffAssignmentRepository assignmentRepository;
    private final com.beta.loyalty.repository.receipt.ReceiptClaimRepository claimRepository;
    private final com.beta.loyalty.repository.points.PointsLedgerEntryRepository ledgerRepository;
    private final com.beta.loyalty.service.points.PointsService pointsService;

    @Transactional(readOnly = true)
    public Page<ReceiptResponse> listReceipts(UUID staffUserId, UUID tenantId, UUID venueId, Pageable pageable) {
        requireAssignment(staffUserId, venueId);
        return receiptRepository.findByVenueIdAndTenantId(venueId, tenantId, pageable)
                .map(ReceiptResponse::from);
    }

    @Transactional
    public ReceiptResponse voidReceipt(UUID staffUserId, UUID tenantId, UUID receiptId) {
        Receipt receipt = receiptRepository.findByIdAndTenantId(receiptId, tenantId)
                .orElseThrow(() -> new NotFoundException("Receipt not found"));
        requireAssignment(staffUserId, receipt.getVenue().getId());
        if (receipt.getStatus() == ReceiptStatus.VOID) {
            throw new ConflictException("Receipt is already void");
        }
        receipt.setStatus(ReceiptStatus.VOID);
        receiptRepository.save(receipt);

        // Undo what the receipt paid out: the claim (individual) or every accepted split share
        // is debited back; shares still waiting can no longer be accepted.
        long reversed = 0, notReversed = 0;
        var claimId = claimRepository.findByReceipt_Id(receipt.getId()).map(c -> c.getId()).orElse(null);
        if (claimId != null) {
            var claim = claimRepository.findByIdForUpdate(claimId).orElseThrow();
            java.util.List<UUID> sources = new java.util.ArrayList<>();
            sources.add(claim.getId());
            for (var a : claim.getAllocations()) {
                sources.add(a.getId());
                if (a.getStatus() == com.beta.loyalty.domain.enums.AllocationStatus.PENDING) {
                    a.setStatus(com.beta.loyalty.domain.enums.AllocationStatus.EXPIRED);
                    a.setRespondedAt(java.time.OffsetDateTime.now());
                }
            }
            for (var credit : ledgerRepository.findAllBySourceTypeAndSourceIdIn(
                    com.beta.loyalty.domain.enums.LedgerSourceType.RECEIPT_CLAIM, sources)) {
                long taken = pointsService.reverseEarn(credit);
                reversed += taken;
                notReversed += credit.getPointsDelta() - taken;
            }
            claim.setStatus(com.beta.loyalty.domain.enums.ReceiptClaimStatus.REJECTED);
            if (claim.getFinalizedAt() == null) claim.setFinalizedAt(java.time.OffsetDateTime.now());
        }
        return ReceiptResponse.voided(receipt, reversed, notReversed);
    }

    private void requireAssignment(UUID staffUserId, UUID venueId) {
        if (!assignmentRepository.isAssignedOrOwner(staffUserId, venueId)) {
            throw new ForbiddenException("Staff not assigned to this venue");
        }
    }
}
