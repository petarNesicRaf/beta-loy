package com.beta.loyalty.service.redemption;

import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.repository.customer.CustomerRepository;
import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.enums.RedemptionStatus;
import com.beta.loyalty.domain.enums.RewardStatus;
import com.beta.loyalty.domain.RedemptionRequest;
import com.beta.loyalty.domain.Reward;
import com.beta.loyalty.dto.redemption.CreateRedemptionRequestDto;
import com.beta.loyalty.dto.redemption.RedemptionRequestDto;
import com.beta.loyalty.repository.points.PointsAccountRepository;
import com.beta.loyalty.repository.redemption.RedemptionRequestRepository;
import com.beta.loyalty.repository.reward.RewardRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RedemptionRequestService {
    // At most this many PENDING requests per customer at once - a soft cap so one account can't
    // flood the staff queue with requests that each expire in 5 minutes.
    private static final int MAX_PENDING_PER_CUSTOMER = 10;

    private final RewardRepository rewardRepository;
    private final RedemptionRequestRepository redemptionRequestRepository;
    private final CustomerRepository customerRepository;
    private final PointsAccountRepository pointsAccountRepository;

    @Transactional
    public RedemptionRequestDto create(UUID customerId, UUID venueId, CreateRedemptionRequestDto req) {

        if (req.idempotencyKey() != null && !req.idempotencyKey().isBlank()) {
            var existing = redemptionRequestRepository.findByCustomerIdAndIdempotencyKey(customerId, req.idempotencyKey());
            if (existing.isPresent()) return toDto(existing.get());
        }

        Reward reward = rewardRepository.findByIdAndVenueId(req.rewardId(), venueId)
                .orElseThrow(() -> new IllegalArgumentException("Reward not found for venue"));

        if (reward.getStatus() != RewardStatus.ACTIVE) throw new com.beta.loyalty.exception.ConflictException("Reward not active");

        OffsetDateTime now = OffsetDateTime.now();
        if (reward.getValidFrom() != null && now.isBefore(reward.getValidFrom())) throw new com.beta.loyalty.exception.ConflictException("Reward not started");
        if (reward.getValidTo() != null && now.isAfter(reward.getValidTo())) throw new com.beta.loyalty.exception.ConflictException("Reward expired");

        // Don't let a customer queue a reward they can't afford (points are only debited at
        // approval, so without this an unaffordable request would just waste staff time).
        long balance = pointsAccountRepository.findBalance(customerId, venueId).orElse(0L);
        if (balance < reward.getPointsCost()) {
            throw new com.beta.loyalty.exception.ConflictException("Insufficient points for this reward");
        }

        // One pending request per reward, and a cap on total pending, to keep the queue sane.
        if (redemptionRequestRepository.existsByCustomer_IdAndReward_IdAndStatus(customerId, reward.getId(), RedemptionStatus.PENDING)) {
            throw new com.beta.loyalty.exception.ConflictException("You already have a pending request for this reward");
        }
        if (redemptionRequestRepository.countByCustomerIdAndStatus(customerId, RedemptionStatus.PENDING) >= MAX_PENDING_PER_CUSTOMER) {
            throw new com.beta.loyalty.exception.ConflictException("Too many pending redemption requests - wait for some to be handled");
        }

        Customer customerRef = customerRepository.getReferenceById(customerId);

        RedemptionRequest rr = new RedemptionRequest();
        rr.setTenantId(reward.getVenue().getTenant().getId()); // ensure venue has tenant loaded or use tenantId field if you store it
        rr.setVenue(reward.getVenue());
        rr.setCustomer(customerRef);
        rr.setReward(reward);

        rr.setPointsCostSnapshot(reward.getPointsCost());
        rr.setStatus(RedemptionStatus.PENDING);
        rr.setRequestedAt(now);
        rr.setExpiresAt(now.plusMinutes(5));

        rr.setCustomerNote(req.customerNote());
        rr.setIdempotencyKey(req.idempotencyKey());

        redemptionRequestRepository.save(rr);
        return toDto(rr);
    }

    @Transactional(readOnly = true)
    public Page<RedemptionRequestDto> getMyHistory(UUID customerId, Pageable pageable) {
        return redemptionRequestRepository.findByCustomerId(customerId, pageable).map(this::toDto);
    }

    @Transactional(readOnly = true)
    public RedemptionRequestDto getMyOne(UUID customerId, UUID redemptionId) {
        return redemptionRequestRepository.findByIdAndCustomerId(redemptionId, customerId)
                .map(this::toDto)
                .orElseThrow(() -> new NotFoundException("Redemption not found"));
    }

    public RedemptionRequestDto toDto(RedemptionRequest rr) {
        return new RedemptionRequestDto(
                rr.getId(),
                rr.getVenue().getId(),
                rr.getReward().getId(),
                rr.getCustomer().getId(),
                rr.effectiveStatus(OffsetDateTime.now()),
                rr.getPointsCostSnapshot(),
//                rr.getRedemptionCode(),
                rr.getRequestedAt(),
                rr.getExpiresAt(),
                rr.getApprovedAt(),
                rr.getRejectedAt(),
                rr.getFulfilledAt()
        );
    }

}
