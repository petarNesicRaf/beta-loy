package com.beta.loyalty.service.redemption;

import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.RedemptionRequest;
import com.beta.loyalty.domain.enums.DecisionType;
import com.beta.loyalty.domain.enums.RedemptionStatus;
import com.beta.loyalty.dto.redemption.StaffRedemptionCodeResponse;
import com.beta.loyalty.exception.ConflictException;
import com.beta.loyalty.exception.ForbiddenException;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.repository.points.PointsAccountRepository;
import com.beta.loyalty.repository.redemption.RedemptionRequestRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Staff side of the code redemption flow - the scanner. Staff scan the customer's QR (or type the
 * 6 digits), see who it is and what it costs (preview), then press "Potvrdi" (confirm: points are
 * debited now) or "Odbij" (reject).
 *
 * Rules enforced here:
 * - a code only works in the venue it was made for, and only for staff assigned to that venue;
 * - a code is used once: confirm/reject lock the PENDING row (SELECT ... FOR UPDATE), so when two
 *   staff confirm the same code at once, the second one waits and then finds it no longer PENDING
 *   and gets "Kod je već iskorišćen";
 * - an expired code is reported as expired;
 * - without enough points the preview says so and confirm is refused, nothing is debited;
 * - the confirming staff member is stored on the RedemptionDecision (for abuse detection);
 * - wrong codes count against RedemptionCodeGuard, which blocks guessing.
 */
@Service
@RequiredArgsConstructor
public class StaffRedemptionCodeService {

    private final RedemptionRequestRepository redemptionRequestRepository;
    private final VenueStaffAssignmentRepository staffAssignmentRepository;
    private final PointsAccountRepository pointsAccountRepository;
    private final RedemptionDecisionService decisionService;
    private final RedemptionCodeGuard guard;
    private final com.beta.loyalty.repository.staff.StaffUserRepository staffUserRepository;

    /** After a scan: everything staff need to decide. Changes nothing. */
    @Transactional(readOnly = true)
    public StaffRedemptionCodeResponse preview(UUID staffUserId, UUID venueId, String rawCode) {
        String code = RedemptionCodeGenerator.normalize(rawCode);
        requireAssigned(staffUserId, venueId);
        guard.ensureNotBlocked(staffUserId, venueId);

        OffsetDateTime now = OffsetDateTime.now();
        RedemptionRequest rr = redemptionRequestRepository.findFirstByVenue_IdAndCodeOrderByRequestedAtDesc(venueId, code)
                .orElseThrow(() -> unknownCode(staffUserId, venueId, code));
        requireUsable(staffUserId, venueId, rr, now);

        long balance = balanceOf(rr);
        boolean enough = balance >= rr.getPointsCostSnapshot();
        boolean own = staffUserRepository.findById(staffUserId)
                .map(s -> RedemptionDecisionService.isOwnRequest(s, rr)).orElse(false);
        String message = own ? RedemptionCodeMessages.OWN_REWARD
                : enough ? RedemptionCodeMessages.READY_TO_CONFIRM
                : RedemptionCodeMessages.insufficientPoints(balance, rr.getPointsCostSnapshot());
        return toResponse(rr, RedemptionStatus.PENDING, balance, enough && !own, message);
    }

    /** "Potvrdi": debit the points and mark the reward as given. */
    @Transactional
    public StaffRedemptionCodeResponse confirm(UUID staffUserId, UUID venueId, String rawCode) {
        String code = RedemptionCodeGenerator.normalize(rawCode);
        requireAssigned(staffUserId, venueId);
        guard.ensureNotBlocked(staffUserId, venueId);

        OffsetDateTime now = OffsetDateTime.now();
        RedemptionRequest rr = lockPending(staffUserId, venueId, code, now);

        long balance = balanceOf(rr);
        if (balance < rr.getPointsCostSnapshot()) {
            throw new ConflictException(RedemptionCodeMessages.insufficientPoints(balance, rr.getPointsCostSnapshot()));
        }

        decisionService.applyDecision(staffUserId, rr, DecisionType.APPROVE, null, now);

        boolean approved = rr.getStatus() == RedemptionStatus.APPROVED;
        long balanceNow = approved ? balance - rr.getPointsCostSnapshot() : balance;
        return toResponse(rr, rr.getStatus(), balanceNow, false, RedemptionCodeMessages.afterDecision(rr));
    }

    /** "Odbij": nothing is debited; the customer's screen shows "odbijeno" (with the reason, if any). */
    @Transactional
    public StaffRedemptionCodeResponse reject(UUID staffUserId, UUID venueId, String rawCode, String reason) {
        String code = RedemptionCodeGenerator.normalize(rawCode);
        requireAssigned(staffUserId, venueId);
        guard.ensureNotBlocked(staffUserId, venueId);

        OffsetDateTime now = OffsetDateTime.now();
        RedemptionRequest rr = lockPending(staffUserId, venueId, code, now);

        String trimmed = reason == null || reason.isBlank() ? null : reason.trim();
        decisionService.applyDecision(staffUserId, rr, DecisionType.REJECT, trimmed, now);
        return toResponse(rr, rr.getStatus(), balanceOf(rr), false, RedemptionCodeMessages.REJECTED_STAFF);
    }

    // The PENDING request behind the code, locked for this transaction. If there is none (never
    // existed, other venue, or someone else just decided it), explain why.
    private RedemptionRequest lockPending(UUID staffUserId, UUID venueId, String code, OffsetDateTime now) {
        RedemptionRequest rr = redemptionRequestRepository.findPendingByVenueAndCodeForUpdate(venueId, code)
                .orElse(null);
        if (rr == null) {
            RedemptionRequest latest = redemptionRequestRepository
                    .findFirstByVenue_IdAndCodeOrderByRequestedAtDesc(venueId, code)
                    .orElseThrow(() -> unknownCode(staffUserId, venueId, code));
            requireUsable(staffUserId, venueId, latest, now); // throws: it's not PENDING
            throw new ConflictException(RedemptionCodeMessages.ALREADY_USED); // defensive, not reached
        }
        requireUsable(staffUserId, venueId, rr, now); // still within its 5 minutes?
        return rr;
    }

    private void requireUsable(UUID staffUserId, UUID venueId, RedemptionRequest rr, OffsetDateTime now) {
        RedemptionStatus status = rr.effectiveStatus(now);
        if (status == RedemptionStatus.PENDING) return;
        // Not a miss: a real code that is expired/used/rejected (a re-scan right after confirming,
        // preview + confirm of a stale code) must not count toward blocking the venue's scanner.
        // Only codes that don't exist here (unknownCode) count.
        throw new ConflictException(RedemptionCodeMessages.notUsableForStaff(status));
    }

    private RuntimeException unknownCode(UUID staffUserId, UUID venueId, String code) {
        guard.recordMiss(staffUserId, venueId);
        if (redemptionRequestRepository.existsByCodeAndStatusAndVenue_IdNot(code, RedemptionStatus.PENDING, venueId)) {
            return new ForbiddenException(RedemptionCodeMessages.WRONG_VENUE);
        }
        return new NotFoundException(RedemptionCodeMessages.NOT_FOUND);
    }

    private void requireAssigned(UUID staffUserId, UUID venueId) {
        if (!staffAssignmentRepository.existsByStaffUserIdAndVenueIdAndActiveTrue(staffUserId, venueId)) {
            throw new ForbiddenException(RedemptionCodeMessages.STAFF_NOT_ASSIGNED);
        }
    }

    private long balanceOf(RedemptionRequest rr) {
        return pointsAccountRepository.findBalance(rr.getCustomer().getId(), rr.getVenue().getId()).orElse(0L);
    }

    private static StaffRedemptionCodeResponse toResponse(RedemptionRequest rr, RedemptionStatus status,
                                                          long balance, boolean canConfirm, String message) {
        Customer c = rr.getCustomer();
        long cost = rr.getPointsCostSnapshot();
        long after = status == RedemptionStatus.PENDING ? balance - cost : balance;
        return new StaffRedemptionCodeResponse(
                rr.getId(),
                rr.getCode(),
                status,
                c.getId(),
                c.getDisplayName(),
                c.getUsername(),
                rr.getReward().getId(),
                rr.getReward().getName(),
                cost,
                balance,
                after,
                canConfirm,
                message,
                rr.getExpiresAt()
        );
    }
}
