package com.beta.loyalty.service.customer;

import com.beta.loyalty.dto.customer.CustomerBalanceResponse;
import com.beta.loyalty.dto.customer.StaffCustomerResponse;
import com.beta.loyalty.dto.redemption.RedemptionRequestDto;
import com.beta.loyalty.domain.RedemptionRequest;
import com.beta.loyalty.exception.ForbiddenException;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.repository.customer.CustomerRepository;
import com.beta.loyalty.repository.points.PointsAccountRepository;
import com.beta.loyalty.repository.redemption.RedemptionRequestRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class StaffCustomerService {

    private final CustomerRepository customerRepository;
    private final PointsAccountRepository pointsAccountRepository;
    private final RedemptionRequestRepository redemptionRequestRepository;
    private final VenueStaffAssignmentRepository assignmentRepository;
    private final com.beta.loyalty.repository.venue.VenueRepository venueRepository;

    private static final int MAX_PAGE_SIZE = 50;

    @Transactional(readOnly = true)
    public Page<StaffCustomerResponse> search(UUID staffUserId, UUID venueId, String q, Pageable pageable) {
        requireAssignment(staffUserId, venueId);

        String query = (q == null) ? "" : q.trim().toLowerCase();
        if (query.length() < 2) { // no 1-char enumeration
            return Page.empty(pageable);
        }
        String escaped = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");

        Pageable capped = pageable.getPageSize() > MAX_PAGE_SIZE
                ? org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(), MAX_PAGE_SIZE, pageable.getSort())
                : pageable;

        return customerRepository.searchAtVenueByUsernameOrName(venueId, escaped, capped)
                .map(StaffCustomerResponse::from);
    }

    @Transactional(readOnly = true)
    public CustomerBalanceResponse getBalance(UUID staffUserId, UUID customerId, UUID venueId) {
        requireAssignment(staffUserId, venueId);
        if (!customerRepository.existsById(customerId)) {
            throw new NotFoundException("Customer not found");
        }
        long balance = pointsAccountRepository.findBalance(customerId, venueId).orElse(0L);
        return new CustomerBalanceResponse(customerId, venueId, balance);
    }

    @Transactional(readOnly = true)
    public Page<RedemptionRequestDto> getCustomerRedemptions(
            UUID staffUserId, UUID customerId, UUID venueId, Pageable pageable) {
        requireAssignment(staffUserId, venueId);
        if (!customerRepository.existsById(customerId)) {
            throw new NotFoundException("Customer not found");
        }
        return redemptionRequestRepository
                .findByCustomerIdAndVenueId(customerId, venueId, pageable)
                .map(this::toDto);
    }

    private RedemptionRequestDto toDto(RedemptionRequest rr) {
        return new RedemptionRequestDto(
                rr.getId(), rr.getVenue().getId(), rr.getReward().getId(),
                rr.getCustomer().getId(), rr.effectiveStatus(java.time.OffsetDateTime.now()), rr.getPointsCostSnapshot(),
                rr.getRequestedAt(), rr.getExpiresAt(), rr.getApprovedAt(),
                rr.getRejectedAt(), rr.getFulfilledAt()
        );
    }

    // Staff: assigned to the venue. Owner: any venue of their own tenant (owners are tenant-wide
    // and usually assigned to none or only their first venue).
    private void requireAssignment(UUID staffUserId, UUID venueId) {
        if (assignmentRepository.existsByStaffUserIdAndVenueIdAndActiveTrue(staffUserId, venueId)) return;
        var principal = com.beta.loyalty.security.CurrentUser.principal().orElse(null);
        boolean ownerOfVenue = principal != null && principal.tenantId() != null
                && com.beta.loyalty.security.CurrentUser.hasRole("OWNER")
                && venueRepository.findByIdAndTenantId(venueId, principal.tenantId()).isPresent();
        if (!ownerOfVenue) {
            throw new ForbiddenException("Staff not assigned to this venue");
        }
    }
}
