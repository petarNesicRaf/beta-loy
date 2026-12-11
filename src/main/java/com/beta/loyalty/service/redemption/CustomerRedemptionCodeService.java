package com.beta.loyalty.service.redemption;

import com.beta.loyalty.domain.PointsAccount;
import com.beta.loyalty.domain.RedemptionRequest;
import com.beta.loyalty.domain.Reward;
import com.beta.loyalty.domain.enums.RedemptionStatus;
import com.beta.loyalty.domain.enums.RewardStatus;
import com.beta.loyalty.dto.redemption.RedemptionCodeResponse;
import com.beta.loyalty.exception.ConflictException;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.repository.customer.CustomerRepository;
import com.beta.loyalty.repository.points.PointsAccountRepository;
import com.beta.loyalty.repository.redemption.RedemptionRequestRepository;
import com.beta.loyalty.repository.reward.RewardRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/**
 * Customer side of the code redemption flow: the customer picks a reward and gets a QR + 6-digit
 * code valid for 5 minutes. NO points are taken here - only when staff confirm the code
 * (StaffRedemptionCodeService). Cancelling or letting it expire leaves everything as it was.
 *
 * One active code per customer per venue: asking again for the same reward returns the same code
 * (double tap / reopening the app), asking for a different one while a code is active is refused.
 */
@Service
@RequiredArgsConstructor
public class CustomerRedemptionCodeService {

    public static final int CODE_VALID_MINUTES = 5;
    private static final int MAX_CODE_ATTEMPTS = 20;

    private final RewardRepository rewardRepository;
    private final RedemptionRequestRepository redemptionRequestRepository;
    private final CustomerRepository customerRepository;
    private final PointsAccountRepository pointsAccountRepository;
    private final RedemptionCodeGenerator codeGenerator;
    private final com.beta.loyalty.repository.venue.VenueRepository venueRepository;

    @Transactional
    public RedemptionCodeResponse create(UUID customerId, UUID venueId, UUID rewardId) {
        OffsetDateTime now = OffsetDateTime.now();

        Reward reward = rewardRepository.findByIdAndVenueId(rewardId, venueId)
                .orElseThrow(() -> new NotFoundException(RedemptionCodeMessages.REWARD_NOT_FOUND));
        if (reward.getStatus() != RewardStatus.ACTIVE) {
            throw new ConflictException(RedemptionCodeMessages.REWARD_NOT_ACTIVE);
        }
        if (reward.getValidFrom() != null && now.isBefore(reward.getValidFrom())) {
            throw new ConflictException(RedemptionCodeMessages.REWARD_NOT_STARTED);
        }
        if (reward.getValidTo() != null && now.isAfter(reward.getValidTo())) {
            throw new ConflictException(RedemptionCodeMessages.REWARD_ENDED);
        }

        // Locking the customer's points account at this venue serializes concurrent "create code"
        // calls of the same customer, so a double tap can't produce two active codes.
        Optional<PointsAccount> account = pointsAccountRepository.findForUpdate(customerId, venueId);
        long balance = account.map(PointsAccount::getCurrentBalance).orElse(0L);
        if (balance < reward.getPointsCost()) {
            throw new ConflictException(RedemptionCodeMessages.CUSTOMER_INSUFFICIENT_POINTS);
        }

        Optional<RedemptionRequest> latest = redemptionRequestRepository
                .findFirstByCustomer_IdAndVenue_IdAndCodeIsNotNullOrderByRequestedAtDesc(customerId, venueId);
        if (latest.isPresent()) {
            RedemptionRequest current = latest.get();
            RedemptionStatus status = current.effectiveStatus(now);
            if (status == RedemptionStatus.PENDING) {
                if (current.getReward().getId().equals(reward.getId())) {
                    return RedemptionCodeResponse.from(current, now); // same reward: same code
                }
                throw new ConflictException(RedemptionCodeMessages.alreadyHasActiveCode(current.getReward().getName()));
            }
            // An expired-but-still-PENDING row is left to RedemptionExpiryJob: writing it here would
            // lock request after account, the opposite order of staff confirm (request, then account),
            // and the two could deadlock right at the expiry moment.
        }

        RedemptionRequest rr = new RedemptionRequest();
        rr.setTenantId(reward.getVenue().getTenant().getId());
        rr.setVenue(reward.getVenue());
        rr.setCustomer(customerRepository.getReferenceById(customerId));
        rr.setReward(reward);
        rr.setPointsCostSnapshot(reward.getPointsCost());
        rr.setStatus(RedemptionStatus.PENDING);
        rr.setRequestedAt(now);
        rr.setExpiresAt(now.plusMinutes(CODE_VALID_MINUTES));
        // One code creation per venue at a time: two customers can't both pick the same free code
        // between the check and the insert. Lock order: points account, then venue (nothing takes
        // them the other way round).
        venueRepository.findByIdForUpdate(venueId);
        rr.setCode(uniqueCode(venueId));

        redemptionRequestRepository.save(rr);
        return RedemptionCodeResponse.from(rr, now);
    }

    /**
     * The customer's latest code at the venue, whatever its state - the QR screen calls this when
     * it opens (so the code survives leaving the app) and polls it every 2-3 s to show
     * "potvrđeno"/"odbijeno"/"isteklo" as soon as it happens.
     */
    @Transactional(readOnly = true)
    public Optional<RedemptionCodeResponse> current(UUID customerId, UUID venueId) {
        OffsetDateTime now = OffsetDateTime.now();
        return redemptionRequestRepository
                .findFirstByCustomer_IdAndVenue_IdAndCodeIsNotNullOrderByRequestedAtDesc(customerId, venueId)
                .map(rr -> RedemptionCodeResponse.from(rr, now));
    }

    /** One code by id (e.g. after a push/deep link). */
    @Transactional(readOnly = true)
    public RedemptionCodeResponse getOne(UUID customerId, UUID redemptionId) {
        return redemptionRequestRepository.findByIdAndCustomerId(redemptionId, customerId)
                .filter(rr -> rr.getCode() != null)
                .map(rr -> RedemptionCodeResponse.from(rr, OffsetDateTime.now()))
                .orElseThrow(() -> new NotFoundException(RedemptionCodeMessages.REDEMPTION_NOT_FOUND));
    }

    /**
     * Customer gave up on the code. Nothing was debited, so the request just ends as EXPIRED right
     * away (the screen shows "isteklo" with the "napravi novi" button).
     */
    @Transactional
    public RedemptionCodeResponse cancel(UUID customerId, UUID redemptionId) {
        OffsetDateTime now = OffsetDateTime.now();
        RedemptionRequest rr = redemptionRequestRepository.findByIdForUpdate(redemptionId)
                .filter(r -> r.getCustomer().getId().equals(customerId) && r.getCode() != null)
                .orElseThrow(() -> new NotFoundException(RedemptionCodeMessages.REDEMPTION_NOT_FOUND));

        if (rr.effectiveStatus(now) != RedemptionStatus.PENDING) {
            if (rr.getStatus() == RedemptionStatus.PENDING) {
                rr.setStatus(RedemptionStatus.EXPIRED); // it had run out anyway
                return RedemptionCodeResponse.from(rr, now);
            }
            throw new ConflictException(RedemptionCodeMessages.CANNOT_CANCEL);
        }
        rr.setStatus(RedemptionStatus.EXPIRED);
        rr.setExpiresAt(now);
        return RedemptionCodeResponse.from(rr, now);
    }

    // A code is unique among the venue's PENDING requests, so a scan maps to exactly one request.
    private String uniqueCode(UUID venueId) {
        for (int i = 0; i < MAX_CODE_ATTEMPTS; i++) {
            String code = codeGenerator.next();
            if (!redemptionRequestRepository.existsByVenue_IdAndCodeAndStatus(venueId, code, RedemptionStatus.PENDING)) {
                return code;
            }
        }
        throw new IllegalStateException("Could not generate a unique redemption code for venue " + venueId);
    }
}
