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
import com.beta.loyalty.service.auth.RefreshTokenService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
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
 * resolves a single venue for STAFF). Re-hiring someone who was disabled reuses their profile, as
 * plain STAFF again.
 *
 * Concurrency: everything that changes one person's requests/profiles (send, approve) first locks
 * that person's customer row, so a double tap can't create two pending requests and two approvals
 * at once can't give one person two profiles or two venues.
 */
@Service
@RequiredArgsConstructor
public class StaffJoinService {

    private static final Logger log = LoggerFactory.getLogger(StaffJoinService.class);

    static final int MAX_PENDING_PER_VENUE = 20;
    static final int MAX_CODE_MISSES = 10;
    static final long CODE_MISS_WINDOW_SECONDS = 3600;
    static final int MAX_NEW_REQUESTS = 10;              // per person per hour (send/cancel loops)
    static final long NEW_REQUESTS_WINDOW_SECONDS = 3600;
    static final int MAX_PAGE_SIZE = 100;

    private final StaffJoinRequestRepository requestRepository;
    private final VenueRepository venueRepository;
    private final CustomerRepository customerRepository;
    private final StaffUserRepository staffUserRepository;
    private final VenueStaffAssignmentRepository assignmentRepository;
    private final RoleRepository roleRepository;
    private final RedisCounter counter;
    private final RefreshTokenService refreshTokenService;
    private final org.springframework.context.ApplicationEventPublisher events;

    // ------------------------------------------------------------------ the person (customer token)

    @Transactional
    public StaffJoinRequestResponse request(UUID customerId, String rawJoinCode) {
        ensureUnder(missKey(customerId), MAX_CODE_MISSES, CODE_MISS_WINDOW_SECONDS, StaffJoinMessages.TOO_MANY_ATTEMPTS);

        Venue venue = VenueJoinCodeService.lookupKeys(rawJoinCode).stream()
                .map(venueRepository::findByJoinCode)
                .flatMap(Optional::stream)
                .findFirst()
                .orElse(null);
        if (venue == null) {
            bump(missKey(customerId), CODE_MISS_WINDOW_SECONDS);
            throw new NotFoundException(StaffJoinMessages.CODE_NOT_FOUND);
        }
        if (venue.getStatus() != VenueStatus.ACTIVE) {
            throw new ConflictException(StaffJoinMessages.VENUE_INACTIVE);
        }

        Customer person = lockPerson(customerId);
        requireNotWorkingInTenant(customerId, venue);

        // Sending twice (double tap, reinstall) returns the request already waiting. The person's
        // row is locked, so two concurrent sends see each other.
        Optional<StaffJoinRequest> pending = requestRepository
                .findFirstByCustomer_IdAndVenue_IdAndStatus(customerId, venue.getId(), StaffJoinRequestStatus.PENDING);
        if (pending.isPresent()) return StaffJoinRequestResponse.from(pending.get());

        if (requestRepository.countByVenue_IdAndStatus(venue.getId(), StaffJoinRequestStatus.PENDING) >= MAX_PENDING_PER_VENUE) {
            throw new ConflictException(StaffJoinMessages.TOO_MANY_PENDING);
        }
        ensureUnder(newRequestsKey(customerId), MAX_NEW_REQUESTS, NEW_REQUESTS_WINDOW_SECONDS,
                StaffJoinMessages.TOO_MANY_REQUESTS);

        StaffJoinRequest r = new StaffJoinRequest();
        r.setVenue(venue);
        r.setCustomer(person);
        r.setStatus(StaffJoinRequestStatus.PENDING);
        r.setRequestedAt(OffsetDateTime.now());
        requestRepository.save(r);
        bump(newRequestsKey(customerId), NEW_REQUESTS_WINDOW_SECONDS);
        events.publishEvent(new com.beta.loyalty.notification.PushEvents.StaffJoinRequested(venue.getTenant().getId(), r.getId(), venue.getId(),
                venue.getName(), person.getDisplayName() != null ? person.getDisplayName() : person.getUsername()));
        return StaffJoinRequestResponse.from(r);
    }

    @Transactional(readOnly = true)
    public List<StaffJoinRequestResponse> mine(UUID customerId) {
        return requestRepository.findTop20ByCustomer_IdOrderByRequestedAtDesc(customerId).stream()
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

    /** Newest first, filtered and paged in the database (at most 100 per page). */
    @Transactional(readOnly = true)
    public Page<StaffJoinRequestResponse> listForOwner(UUID tenantId, UUID venueId, StaffJoinRequestStatus status,
                                                       Pageable pageable) {
        Pageable p = PageRequest.of(pageable.getPageNumber(), Math.min(Math.max(pageable.getPageSize(), 1), MAX_PAGE_SIZE),
                Sort.by(Sort.Direction.DESC, "requestedAt"));
        Page<StaffJoinRequest> page;
        if (venueId == null && status == null) page = requestRepository.findByVenue_Tenant_Id(tenantId, p);
        else if (status == null) page = requestRepository.findByVenue_Tenant_IdAndVenue_Id(tenantId, venueId, p);
        else if (venueId == null) page = requestRepository.findByVenue_Tenant_IdAndStatus(tenantId, status, p);
        else page = requestRepository.findByVenue_Tenant_IdAndVenue_IdAndStatus(tenantId, venueId, status, p);
        return page.map(StaffJoinRequestResponse::from);
    }

    /**
     * Lets the person in: creates (or re-activates, as plain STAFF) their profile in this tenant,
     * linked to their Google/Apple account, assigned to the request's venue. The person's other
     * pending requests in this tenant are closed, since they could no longer be approved.
     *
     * @param ownerStaffId who approved; null only for the test shortcut (DevStaffShortcutService)
     */
    @Transactional
    public StaffJoinRequestResponse approve(UUID ownerStaffId, UUID tenantId, UUID requestId) {
        // Lock order everywhere: person first, then request rows. (Locking the request first and
        // then the person could deadlock with a concurrent approve of the same person's other
        // request, which this method also updates below.) The person id is read without loading
        // the request, so the locked read below is the first, fresh load of it.
        UUID personId = requestRepository.findCustomerIdById(requestId)
                .orElseThrow(() -> new NotFoundException(StaffJoinMessages.REQUEST_NOT_FOUND));
        Customer person = lockPerson(personId);
        StaffJoinRequest r = lockForTenant(tenantId, requestId);
        requirePending(r);

        Venue venue = r.getVenue();
        if (venue.getStatus() != VenueStatus.ACTIVE) {
            throw new ConflictException(StaffJoinMessages.VENUE_INACTIVE);
        }
        requireNotWorkingInTenant(person.getId(), venue);

        Tenant tenant = venue.getTenant();
        StaffUser staff = staffUserRepository.findByTenant_IdAndCustomer_Id(tenantId, person.getId()).orElse(null);
        if (staff == null) {
            staff = new StaffUser();
            staff.setTenant(tenant);
            staff.setCustomer(person);   // name/email are read through this link, never copied
        } else {
            // Re-hire of someone disabled (or left without a venue): back as plain STAFF, whatever
            // they were before - the owner approved a staff request, not a promotion.
            assignmentRepository.findAllByStaffUserIdAndActiveTrue(staff.getId()).forEach(a -> a.setActive(false));
            staff.setDisplayName(null);
        }
        staff.setStatus(StaffStatus.ACTIVE);
        staff.setRoles(new HashSet<>(Set.of(staffRole(tenant))));
        staff = staffUserRepository.save(staff);
        assignTo(staff, venue);

        OffsetDateTime now = OffsetDateTime.now();
        r.setStatus(StaffJoinRequestStatus.APPROVED);
        r.setDecidedBy(ownerStaffId == null ? null : staffUserRepository.getReferenceById(ownerStaffId));
        r.setDecidedAt(now);
        r.setStaffUser(staff);

        for (StaffJoinRequest other : requestRepository.findAllByCustomer_IdAndStatus(person.getId(), StaffJoinRequestStatus.PENDING)) {
            if (!other.getId().equals(r.getId()) && other.getVenue().getTenant().getId().equals(tenantId)) {
                other.setStatus(StaffJoinRequestStatus.CANCELLED);
                other.setDecidedAt(now);
            }
        }
        log.info("Staff join request approved requestId={} venueId={} staffUserId={} by={}",
                r.getId(), venue.getId(), staff.getId(), ownerStaffId);
        events.publishEvent(new com.beta.loyalty.notification.PushEvents.StaffJoinDecided(person.getId(), r.getId(), venue.getId(), venue.getName(),
                staff.getId(), true));
        return StaffJoinRequestResponse.from(r);
    }

    @Transactional
    public StaffJoinRequestResponse reject(UUID ownerStaffId, UUID tenantId, UUID requestId) {
        StaffJoinRequest r = lockForTenant(tenantId, requestId);
        requirePending(r);
        r.setStatus(StaffJoinRequestStatus.REJECTED);
        r.setDecidedBy(staffUserRepository.getReferenceById(ownerStaffId));
        r.setDecidedAt(OffsetDateTime.now());
        events.publishEvent(new com.beta.loyalty.notification.PushEvents.StaffJoinDecided(r.getCustomer().getId(), r.getId(), r.getVenue().getId(),
                r.getVenue().getName(), null, false));
        return StaffJoinRequestResponse.from(r);
    }

    // ------------------------------------------------------------------ account deletion

    /**
     * The person deleted their account: every staff profile linked to it is disabled and logged out
     * everywhere, any copied name is cleared, pending requests are cancelled.
     */
    @Transactional
    public void endAllForPerson(UUID customerId) {
        customerRepository.findByIdForUpdate(customerId); // same lock order as approve()
        for (StaffUser s : staffUserRepository.findAllByCustomer_Id(customerId)) {
            s.setStatus(StaffStatus.DISABLED);
            s.setDisplayName(null);
            assignmentRepository.findAllByStaffUserIdAndActiveTrue(s.getId()).forEach(a -> a.setActive(false));
            refreshTokenService.revokeAll(s.getId());
        }
        OffsetDateTime now = OffsetDateTime.now();
        for (StaffJoinRequest r : requestRepository.findAllByCustomer_IdAndStatus(customerId, StaffJoinRequestStatus.PENDING)) {
            r.setStatus(StaffJoinRequestStatus.CANCELLED);
            r.setDecidedAt(now);
        }
    }

    // ------------------------------------------------------------------ helpers

    // Already an active staff member somewhere in this venue's business? (v1: one venue per business)
    private void requireNotWorkingInTenant(UUID customerId, Venue venue) {
        Optional<StaffUser> existing = staffUserRepository.findByTenant_IdAndCustomer_Id(venue.getTenant().getId(), customerId);
        if (existing.isEmpty() || existing.get().getStatus() != StaffStatus.ACTIVE) return;
        // An active owner has no venue assignment; approving a staff request must not demote them.
        if (existing.get().getRoles().stream().anyMatch(role -> "OWNER".equalsIgnoreCase(role.getName()))) {
            throw new ConflictException(StaffJoinMessages.ALREADY_OWNER);
        }
        List<VenueStaffAssignment> active = assignmentRepository.findAllByStaffUserIdAndActiveTrue(existing.get().getId());
        if (active.stream().anyMatch(a -> a.getVenue().getId().equals(venue.getId()))) {
            throw new ConflictException(StaffJoinMessages.ALREADY_STAFF_HERE);
        }
        if (!active.isEmpty()) {
            throw new ConflictException(StaffJoinMessages.alreadyStaffInTenant(active.get(0).getVenue().getName()));
        }
    }

    private Customer lockPerson(UUID customerId) {
        return customerRepository.findByIdForUpdate(customerId)
                .orElseThrow(() -> new NotFoundException("Customer not found"));
    }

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

    Role staffRole(Tenant tenant) {
        return roleRepository.findByTenantAndName(tenant, "STAFF").orElseGet(() -> {
            Role role = new Role();
            role.setTenant(tenant);
            role.setName("STAFF");
            return roleRepository.save(role);
        });
    }

    // Redis counters; fail open like the rest of the rate limiting.
    private void ensureUnder(String key, int max, long windowSeconds, String message) {
        try {
            if (counter.get(key) >= max) {
                long ttl = counter.ttlSeconds(key);
                throw new TooManyRequestsException(message, ttl > 0 ? ttl : windowSeconds);
            }
        } catch (TooManyRequestsException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Staff join limiter unavailable, allowing (fail-open): {}", e.getMessage());
        }
    }

    private void bump(String key, long windowSeconds) {
        try {
            counter.increment(key, windowSeconds);
        } catch (Exception e) {
            log.warn("Staff join limiter unavailable, not counted: {}", e.getMessage());
        }
    }

    private static String missKey(UUID customerId) {
        return "staff-join-miss:customer:" + customerId;
    }

    private static String newRequestsKey(UUID customerId) {
        return "staff-join-new:customer:" + customerId;
    }
}
