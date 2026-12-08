package com.beta.loyalty.service.staff;

import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.Role;
import com.beta.loyalty.domain.StaffJoinRequest;
import com.beta.loyalty.domain.StaffUser;
import com.beta.loyalty.domain.Tenant;
import com.beta.loyalty.domain.Venue;
import com.beta.loyalty.domain.VenueStaffAssignment;
import com.beta.loyalty.domain.enums.StaffJoinRequestStatus;
import com.beta.loyalty.domain.enums.StaffStatus;
import com.beta.loyalty.domain.enums.VenueStatus;
import com.beta.loyalty.dto.staff.StaffJoinRequestResponse;
import com.beta.loyalty.exception.ConflictException;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.exception.TooManyRequestsException;
import com.beta.loyalty.repository.customer.CustomerRepository;
import com.beta.loyalty.repository.staff.RoleRepository;
import com.beta.loyalty.repository.staff.StaffJoinRequestRepository;
import com.beta.loyalty.repository.staff.StaffUserRepository;
import com.beta.loyalty.repository.venue.VenueRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import com.beta.loyalty.security.ratelimit.RedisCounter;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Staff joining a venue without the owner creating accounts or passwords:
 * <ol>
 *   <li>the person signs in with Google/Apple (a customer account) and sends the venue's join code;</li>
 *   <li>the owner sees the request (name, username, email from that account) and approves or rejects;</li>
 *   <li>approval creates a STAFF profile in the owner's tenant, linked to that customer and assigned to
 *       the venue; the person then switches to the staff role (AuthService.switchRole).</li>
 * </ol>
 * One person has at most one staff profile per tenant, working at one venue of it (the login
 * resolves a single venue for STAFF). Re-hiring someone who was disabled reuses their profile.
 */
@Service
@RequiredArgsConstructor
public class StaffJoinService {

    private static final Logger log = LoggerFactory.getLogger(StaffJoinService.class);

    static final int MAX_PENDING_PER_VENUE = 20;
    static final int MAX_CODE_MISSES = 10;
    static final long CODE_MISS_WINDOW_SECONDS = 3600;

    private final StaffJoinRequestRepository requestRepository;
    private final VenueRepository venueRepository;
    private final CustomerRepository customerRepository;
    private final StaffUserRepository staffUserRepository;
    private final VenueStaffAssignmentRepository assignmentRepository;
    private final RoleRepository roleRepository;
    private final RedisCounter counter;

    // ------------------------------------------------------------------ the person (customer token)

    @Transactional
    public StaffJoinRequestResponse request(UUID customerId, String rawJoinCode) {
        ensureNotBlocked(customerId);

        Venue venue = venueRepository.findByJoinCode(VenueJoinCodeService.normalize(rawJoinCode)).orElse(null);
        if (venue == null) {
            recordMiss(customerId);
            throw new NotFoundException(StaffJoinMessages.CODE_NOT_FOUND);
        }
        if (venue.getStatus() != VenueStatus.ACTIVE) {
            throw new ConflictException(StaffJoinMessages.VENUE_INACTIVE);
        }

        UUID tenantId = venue.getTenant().getId();
        Optional<StaffUser> existing = staffUserRepository.findByTenant_IdAndCustomer_Id(tenantId, customerId);
        if (existing.isPresent() && existing.get().getStatus() == StaffStatus.ACTIVE) {
            List<VenueStaffAssignment> active = assignmentRepository.findAllByStaffUserIdAndActiveTrue(existing.get().getId());
            if (active.stream().anyMatch(a -> a.getVenue().getId().equals(venue.getId()))) {
                throw new ConflictException(StaffJoinMessages.ALREADY_STAFF_HERE);
            }
            if (!active.isEmpty()) {
                throw new ConflictException(StaffJoinMessages.alreadyStaffInTenant(active.get(0).getVenue().getName()));
            }
        }

        // Sending twice (double tap, reinstall) returns the request already waiting.
        Optional<StaffJoinRequest> pending = requestRepository
                .findFirstByCustomer_IdAndVenue_IdAndStatus(customerId, venue.getId(), StaffJoinRequestStatus.PENDING);
        if (pending.isPresent()) return StaffJoinRequestResponse.from(pending.get());

        if (requestRepository.countByVenue_IdAndStatus(venue.getId(), StaffJoinRequestStatus.PENDING) >= MAX_PENDING_PER_VENUE) {
            throw new ConflictException(StaffJoinMessages.TOO_MANY_PENDING);
        }

        StaffJoinRequest r = new StaffJoinRequest();
        r.setVenue(venue);
        r.setCustomer(customerRepository.getReferenceById(customerId));
        r.setStatus(StaffJoinRequestStatus.PENDING);
        r.setRequestedAt(OffsetDateTime.now());
        requestRepository.save(r);
        return StaffJoinRequestResponse.from(r);
    }

    @Transactional(readOnly = true)
    public List<StaffJoinRequestResponse> mine(UUID customerId) {
        return requestRepository.findAllByCustomer_IdOrderByRequestedAtDesc(customerId).stream()
                .map(StaffJoinRequestResponse::from)
                .toList();
    }

    @Transactional
    public StaffJoinRequestResponse cancel(UUID customerId, UUID requestId) {
        StaffJoinRequest r = requestRepository.findByIdForUpdate(requestId)
                .filter(x -> x.getCustomer().getId().equals(customerId))
                .orElseThrow(() -> new NotFoundException(StaffJoinMessages.REQUEST_NOT_FOUND));
        requirePending(r);
        r.setStatus(StaffJoinRequestStatus.CANCELLED);
        r.setDecidedAt(OffsetDateTime.now());
        return StaffJoinRequestResponse.from(r);
    }

    // ------------------------------------------------------------------ the owner

    @Transactional(readOnly = true)
    public List<StaffJoinRequestResponse> listForOwner(UUID tenantId, UUID venueId, StaffJoinRequestStatus status) {
        return requestRepository.findAllByVenue_Tenant_IdOrderByRequestedAtDesc(tenantId).stream()
                .filter(r -> venueId == null || r.getVenue().getId().equals(venueId))
                .filter(r -> status == null || r.getStatus() == status)
                .map(StaffJoinRequestResponse::from)
                .toList();
    }

    /**
     * Lets the person in: creates (or re-activates) their STAFF profile in this tenant, linked to
     * their Google/Apple account, assigned to the request's venue. The request row is locked, so two
     * owners approving at once can't create two profiles.
     */
    @Transactional
    public StaffJoinRequestResponse approve(UUID ownerStaffId, UUID tenantId, UUID requestId) {
        StaffJoinRequest r = lockForTenant(tenantId, requestId);
        requirePending(r);

        Venue venue = r.getVenue();
        Customer person = r.getCustomer();
        StaffUser staff = staffUserRepository.findByTenant_IdAndCustomer_Id(tenantId, person.getId()).orElse(null);

        if (staff != null) {
            List<VenueStaffAssignment> active = assignmentRepository.findAllByStaffUserIdAndActiveTrue(staff.getId());
            if (staff.getStatus() == StaffStatus.ACTIVE && !active.isEmpty()) {
                boolean here = active.stream().anyMatch(a -> a.getVenue().getId().equals(venue.getId()));
                throw new ConflictException(here ? StaffJoinMessages.ALREADY_STAFF_HERE
                        : StaffJoinMessages.alreadyStaffInTenant(active.get(0).getVenue().getName()));
            }
            // Re-hire: someone the owner disabled (or left without a venue) comes back.
            staff.setStatus(StaffStatus.ACTIVE);
            active.forEach(a -> a.setActive(false));
        } else {
            Tenant tenant = venue.getTenant();
            staff = new StaffUser();
            staff.setTenant(tenant);
            staff.setCustomer(person);
            staff.setDisplayName(person.getDisplayName() != null ? person.getDisplayName() : person.getUsername());
            staff.setStatus(StaffStatus.ACTIVE);
            Set<Role> roles = new HashSet<>();
            roles.add(staffRole(tenant));
            staff.setRoles(roles);
            staff = staffUserRepository.save(staff);
        }
        assignTo(staff, venue);

        r.setStatus(StaffJoinRequestStatus.APPROVED);
        // null = approved by the test shortcut (DevStaffShortcutService), not by an owner
        r.setDecidedBy(ownerStaffId == null ? null : staffUserRepository.getReferenceById(ownerStaffId));
        r.setDecidedAt(OffsetDateTime.now());
        r.setStaffUser(staff);
        log.info("Staff join request approved requestId={} venueId={} staffUserId={} by={}",
                r.getId(), venue.getId(), staff.getId(), ownerStaffId);
        return StaffJoinRequestResponse.from(r);
    }

    @Transactional
    public StaffJoinRequestResponse reject(UUID ownerStaffId, UUID tenantId, UUID requestId) {
        StaffJoinRequest r = lockForTenant(tenantId, requestId);
        requirePending(r);
        r.setStatus(StaffJoinRequestStatus.REJECTED);
        r.setDecidedBy(staffUserRepository.getReferenceById(ownerStaffId));
        r.setDecidedAt(OffsetDateTime.now());
        return StaffJoinRequestResponse.from(r);
    }

    // ------------------------------------------------------------------ helpers

    private StaffJoinRequest lockForTenant(UUID tenantId, UUID requestId) {
        return requestRepository.findByIdForUpdate(requestId)
                .filter(r -> r.getVenue().getTenant().getId().equals(tenantId))
                .orElseThrow(() -> new NotFoundException(StaffJoinMessages.REQUEST_NOT_FOUND));
    }

    private static void requirePending(StaffJoinRequest r) {
        if (r.getStatus() != StaffJoinRequestStatus.PENDING) {
            throw new ConflictException(StaffJoinMessages.NOT_PENDING);
        }
    }

    private void assignTo(StaffUser staff, Venue venue) {
        VenueStaffAssignment a = assignmentRepository.findByVenueIdAndStaffUserId(venue.getId(), staff.getId())
                .orElseGet(() -> {
                    VenueStaffAssignment n = new VenueStaffAssignment();
                    n.setVenue(venue);
                    n.setStaffUser(staff);
                    return n;
                });
        a.setActive(true);
        a.setAssignedAt(OffsetDateTime.now());
        assignmentRepository.save(a);
    }

    private Role staffRole(Tenant tenant) {
        return roleRepository.findByTenantAndName(tenant, "STAFF").orElseGet(() -> {
            Role role = new Role();
            role.setTenant(tenant);
            role.setName("STAFF");
            return roleRepository.save(role);
        });
    }

    // Wrong join codes per person; fails open like the rest of the rate limiting.
    private void ensureNotBlocked(UUID customerId) {
        try {
            String key = missKey(customerId);
            if (counter.get(key) >= MAX_CODE_MISSES) {
                long ttl = counter.ttlSeconds(key);
                throw new TooManyRequestsException(StaffJoinMessages.TOO_MANY_ATTEMPTS,
                        ttl > 0 ? ttl : CODE_MISS_WINDOW_SECONDS);
            }
        } catch (TooManyRequestsException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Join code guard unavailable, allowing (fail-open): {}", e.getMessage());
        }
    }

    private void recordMiss(UUID customerId) {
        try {
            counter.increment(missKey(customerId), CODE_MISS_WINDOW_SECONDS);
        } catch (Exception e) {
            log.warn("Join code guard unavailable, miss not recorded: {}", e.getMessage());
        }
    }

    private static String missKey(UUID customerId) {
        return "staff-join-miss:customer:" + customerId;
    }
}
