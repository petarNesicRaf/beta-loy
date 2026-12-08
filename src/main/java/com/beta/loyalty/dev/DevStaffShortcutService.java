package com.beta.loyalty.dev;

import com.beta.loyalty.domain.Role;
import com.beta.loyalty.domain.StaffJoinRequest;
import com.beta.loyalty.domain.StaffUser;
import com.beta.loyalty.domain.Venue;
import com.beta.loyalty.domain.enums.StaffJoinRequestStatus;
import com.beta.loyalty.domain.enums.StaffStatus;
import com.beta.loyalty.domain.enums.VenueStatus;
import com.beta.loyalty.dto.auth.TokenResponse;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.repository.staff.RoleRepository;
import com.beta.loyalty.repository.staff.StaffJoinRequestRepository;
import com.beta.loyalty.repository.staff.StaffUserRepository;
import com.beta.loyalty.repository.venue.VenueRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import com.beta.loyalty.security.CurrentUser;
import com.beta.loyalty.service.auth.AuthService;
import com.beta.loyalty.service.auth.RefreshTokenService;
import com.beta.loyalty.service.staff.StaffJoinService;
import com.beta.loyalty.service.staff.VenueJoinCodeService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.UUID;

/**
 * TEST ONLY (app.dev.staff-shortcut-enabled; startup refuses it under prod). Lets whoever is signed
 * in with Google/Apple become staff (or owner) of a venue in one call, skipping "send the code and
 * wait for the owner". It goes through the real StaffJoinService (request + approve), so the result
 * is exactly what a real approval makes, and then through the real switch-role.
 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.dev.staff-shortcut-enabled", havingValue = "true")
public class DevStaffShortcutService {

    private static final Logger log = LoggerFactory.getLogger(DevStaffShortcutService.class);

    private final VenueRepository venueRepository;
    private final VenueJoinCodeService joinCodeService;
    private final StaffJoinService staffJoinService;
    private final StaffJoinRequestRepository requestRepository;
    private final StaffUserRepository staffUserRepository;
    private final VenueStaffAssignmentRepository assignmentRepository;
    private final RoleRepository roleRepository;
    private final RefreshTokenService refreshTokenService;
    private final AuthService authService;

    /**
     * Makes the current person staff of the venue (venueId, else joinCode, else the first active
     * venue by name) and returns a staff token. Already staff somewhere in that business → moved to
     * this venue. owner=true also gives the OWNER role (owner screens, approving requests).
     */
    @Transactional
    public TokenResponse becomeStaff(UUID venueId, String joinCode, boolean owner) {
        // Always the caller: the token at the end is issued by switchRole for the signed-in person,
        // so the profile must be made for that same person.
        UUID customerId = CurrentUser.requirePrincipal().userId();
        Venue venue = pickVenue(venueId, joinCode);
        UUID tenantId = venue.getTenant().getId();

        // Start clean in this business, so the shortcut works whatever state the last test left.
        staffUserRepository.findByTenant_IdAndCustomer_Id(tenantId, customerId).ifPresent(s -> {
            s.setStatus(StaffStatus.DISABLED);
            assignmentRepository.findAllByStaffUserIdAndActiveTrue(s.getId()).forEach(a -> a.setActive(false));
        });

        String code = joinCodeService.get(tenantId, venue.getId()).joinCode();
        var request = staffJoinService.request(customerId, code);
        var approved = staffJoinService.approve(null, tenantId, request.id());

        // approve() always leaves exactly {STAFF}; OWNER only when asked for this time.
        StaffUser staff = staffUserRepository.findById(approved.staffUserId()).orElseThrow();
        if (owner) {
            staff.getRoles().add(role(venue, "OWNER"));
        }
        log.warn("[DEV] staff shortcut: customer {} is now {} of venue {} ({})",
                customerId, owner ? "OWNER" : "STAFF", venue.getName(), venue.getId());
        return authService.switchRole("STAFF", staff.getId());
    }

    /** Undoes it: every staff profile of this person disabled, pending requests cancelled. */
    @Transactional
    public void leaveAll() {
        UUID customerId = CurrentUser.requirePrincipal().userId();
        for (StaffUser s : staffUserRepository.findAllByCustomer_Id(customerId)) {
            s.setStatus(StaffStatus.DISABLED);
            s.getRoles().removeIf(r -> !"STAFF".equals(r.getName())); // no OWNER left behind
            assignmentRepository.findAllByStaffUserIdAndActiveTrue(s.getId()).forEach(a -> a.setActive(false));
            refreshTokenService.revokeAll(s.getId());
        }
        for (StaffJoinRequest r : requestRepository.findAllByCustomer_IdOrderByRequestedAtDesc(customerId)) {
            if (r.getStatus() == StaffJoinRequestStatus.PENDING) {
                r.setStatus(StaffJoinRequestStatus.CANCELLED);
                r.setDecidedAt(OffsetDateTime.now());
            }
        }
    }

    private Venue pickVenue(UUID venueId, String joinCode) {
        if (venueId != null) {
            return venueRepository.findById(venueId).orElseThrow(() -> new NotFoundException("Venue not found"));
        }
        if (joinCode != null && !joinCode.isBlank()) {
            return VenueJoinCodeService.lookupKeys(joinCode).stream()
                    .map(venueRepository::findByJoinCode).flatMap(java.util.Optional::stream).findFirst()
                    .orElseThrow(() -> new NotFoundException("Venue not found"));
        }
        return venueRepository.findAll().stream()
                .filter(v -> v.getStatus() == VenueStatus.ACTIVE)
                .min(Comparator.comparing(Venue::getName))
                .orElseThrow(() -> new NotFoundException("No active venue"));
    }

    private Role role(Venue venue, String name) {
        return roleRepository.findByTenantAndName(venue.getTenant(), name).orElseGet(() -> {
            Role r = new Role();
            r.setTenant(venue.getTenant());
            r.setName(name);
            return roleRepository.save(r);
        });
    }
}
