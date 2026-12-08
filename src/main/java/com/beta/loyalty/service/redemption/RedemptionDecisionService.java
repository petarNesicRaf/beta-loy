package com.beta.loyalty.service.redemption;

import com.beta.loyalty.domain.enums.DecisionType;
import com.beta.loyalty.domain.enums.RedemptionStatus;
import com.beta.loyalty.domain.RedemptionDecision;
import com.beta.loyalty.domain.RedemptionRequest;
import com.beta.loyalty.domain.Reward;
import com.beta.loyalty.domain.StaffUser;
import com.beta.loyalty.service.points.PointsService;
import com.beta.loyalty.dto.redemption.DecideRedemptionRequest;
import com.beta.loyalty.dto.redemption.RedemptionRequestDto;
import com.beta.loyalty.repository.redemption.RedemptionRequestRepository;
import com.beta.loyalty.repository.reward.RewardRepository;
import com.beta.loyalty.repository.staff.StaffUserRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RedemptionDecisionService {
    // Stored on the decision when an APPROVE is turned into a REJECT automatically.
    public static final String REASON_DAILY_LIMIT = "Daily limit reached";
    public static final String REASON_OUT_OF_STOCK = "Out of stock";

    private final RedemptionRequestRepository redemptionRequestRepository;
    private final VenueStaffAssignmentRepository staffAssignmentRepository;
    private final RewardRepository rewardRepository;
    private final StaffUserRepository staffUserRepository;
    private final PointsService pointsLedgerService;


    @Transactional
    public RedemptionRequestDto decide(UUID staffUserId, UUID redemptionRequestId, DecideRedemptionRequest req) {

        RedemptionRequest rr = redemptionRequestRepository.findByIdForUpdate(redemptionRequestId)
                .orElseThrow(() -> new IllegalArgumentException("RedemptionRequest not found"));

        UUID venueId = rr.getVenue().getId();
        if (!staffAssignmentRepository.existsByStaffUserIdAndVenueIdAndActiveTrue(staffUserId, venueId)) {
            throw new com.beta.loyalty.exception.ForbiddenException("Staff not assigned to venue");
        }

        // idempotent: already decided
        if (rr.getDecision() != null) return toDto(rr);

        OffsetDateTime now = OffsetDateTime.now();

        // lazy expire
        if (rr.getStatus() == RedemptionStatus.PENDING && now.isAfter(rr.getExpiresAt())) {
            rr.setStatus(RedemptionStatus.EXPIRED);
            return toDto(rr);
        }

        if (rr.getStatus() != RedemptionStatus.PENDING) return toDto(rr);

        applyDecision(staffUserId, rr, req.decision(), req.reason(), now);
        return toDto(rr);
    }

    /**
     * Records the staff member's decision on a PENDING, not-expired request (already locked by the
     * caller) and, on APPROVE, debits the points. Who decided is kept on the RedemptionDecision.
     * An APPROVE can still end REJECTED when the daily limit is hit or the reward is out of stock;
     * the reason is stored on the decision. Shared by the queue (decide) and the code scanner.
     */
    public void applyDecision(UUID staffUserId, RedemptionRequest rr, DecisionType decisionType,
                              String reason, OffsetDateTime now) {
        UUID venueId = rr.getVenue().getId();

        StaffUser staffRef = staffUserRepository.getReferenceById(staffUserId);

        // A staff member who is also a customer (same Google/Apple account) can't give themselves
        // a reward - someone else on staff has to confirm it.
        if (decisionType == DecisionType.APPROVE && isOwnRequest(staffRef, rr)) {
            throw new com.beta.loyalty.exception.ForbiddenException(RedemptionCodeMessages.OWN_REWARD);
        }

        RedemptionDecision decision = new RedemptionDecision();
        decision.setRedemptionRequest(rr);
        decision.setStaffUser(staffRef);
        decision.setDecision(decisionType);
        decision.setReason(reason);
        rr.setDecision(decision);

        if (decisionType == DecisionType.REJECT) {
            rr.setStatus(RedemptionStatus.REJECTED);
            rr.setRejectedAt(now);
            return;
        }

        // APPROVE path
        Reward reward = rr.getReward(); // should be fine; else fetch by id

        // daily limit (hard check at approval time)
        if (reward.getPerCustomerLimitPerDay() != null) {
            OffsetDateTime from = now.toLocalDate().atStartOfDay().atOffset(now.getOffset());
            OffsetDateTime to = from.plusDays(1);

            long used = redemptionRequestRepository.countApprovedOrFulfilledInRange(
                    rr.getCustomer().getId(),
                    rr.getReward().getId(),
                    List.of(RedemptionStatus.APPROVED, RedemptionStatus.FULFILLED),
                    from,
                    to
            );

            if (used >= reward.getPerCustomerLimitPerDay()) {
                rr.setStatus(RedemptionStatus.REJECTED);
                rr.setRejectedAt(now);
                decision.setDecision(DecisionType.REJECT);
                decision.setReason(REASON_DAILY_LIMIT);
                return;
            }
        }

        // stock check (atomic decrement if stock limited)
        if (reward.getStock() != null) {
            int updated = rewardRepository.decrementStockIfAvailable(reward.getId());
            if (updated != 1) {
                rr.setStatus(RedemptionStatus.REJECTED);
                rr.setRejectedAt(now);
                decision.setDecision(DecisionType.REJECT);
                decision.setReason(REASON_OUT_OF_STOCK);
                return;
            }
        }

        // debit points through ledger (idempotent by unique constraint + exists check)
        pointsLedgerService.debitForRedemption(
                rr.getTenantId(),
                rr.getCustomer().getId(),
                venueId,
                rr.getId(),
                rr.getPointsCostSnapshot()
        );

        rr.setStatus(RedemptionStatus.APPROVED);
        rr.setApprovedAt(now);

    }

    public static boolean isOwnRequest(StaffUser staff, RedemptionRequest rr) {
        return staff != null && staff.getCustomer() != null && rr.getCustomer() != null
                && staff.getCustomer().getId().equals(rr.getCustomer().getId());
    }

    private RedemptionRequestDto toDto(RedemptionRequest rr) {
        return new RedemptionRequestDto(
                rr.getId(),
                rr.getVenue().getId(),
                rr.getReward().getId(),
                rr.getCustomer().getId(),
                rr.effectiveStatus(OffsetDateTime.now()),
                rr.getPointsCostSnapshot(),
                rr.getRequestedAt(),
                rr.getExpiresAt(),
                rr.getApprovedAt(),
                rr.getRejectedAt(),
                rr.getFulfilledAt()
        );

    }

}
