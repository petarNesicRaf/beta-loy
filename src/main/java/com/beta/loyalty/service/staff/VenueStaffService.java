package com.beta.loyalty.service.staff;

import com.beta.loyalty.domain.Role;
import com.beta.loyalty.domain.StaffUser;
import com.beta.loyalty.domain.Tenant;
import com.beta.loyalty.domain.Venue;
import com.beta.loyalty.domain.VenueStaffAssignment;
import com.beta.loyalty.domain.enums.StaffStatus;
import com.beta.loyalty.dto.staff.CreateStaffRequest;
import com.beta.loyalty.dto.staff.StaffMemberResponse;
import com.beta.loyalty.dto.staff.UpdateStaffRolesRequest;
import com.beta.loyalty.dto.staff.UpdateStaffStatusRequest;
import com.beta.loyalty.exception.ConflictException;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.repository.staff.RoleRepository;
import com.beta.loyalty.repository.staff.StaffUserRepository;
import com.beta.loyalty.repository.tenant.TenantRepository;
import com.beta.loyalty.repository.venue.VenueRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import com.beta.loyalty.service.auth.RefreshTokenService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

// Owner-side staff account management. Every account created here is a standalone login
// (own userId, own audit trail) bound to exactly one venue at creation time - see
// CreateStaffRequest. Only two roles exist - OWNER and STAFF (ASSIGNABLE_ROLES below) -
// which AuthService mints directly as the binary ROLE_OWNER/ROLE_STAFF JWT claim.
@Service
@RequiredArgsConstructor
public class VenueStaffService {
    private static final Set<String> ASSIGNABLE_ROLES = Set.of("OWNER", "STAFF");

    private final StaffUserRepository staffUserRepository;
    private final RoleRepository roleRepository;
    private final TenantRepository tenantRepository;
    private final VenueRepository venueRepository;
    private final VenueStaffAssignmentRepository assignmentRepository;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenService refreshTokenService;

    @Transactional
    public StaffMemberResponse createStaff(UUID tenantId, CreateStaffRequest req) {
        // Unique across ALL tenants: login looks staff up by email platform-wide, so a duplicate in
        // another business would break (or hijack) that person's login.
        String email = req.email().trim().toLowerCase(java.util.Locale.ROOT);
        if (staffUserRepository.existsByEmailIgnoreCase(email)) {
            throw new ConflictException("A staff account with this email already exists");
        }

        Venue venue = venueRepository.findByIdAndTenantId(req.venueId(), tenantId)
                .orElseThrow(() -> new NotFoundException("Venue not found"));

        Tenant tenant = tenantRepository.getReferenceById(tenantId);

        StaffUser staff = new StaffUser();
        staff.setTenant(tenant);
        staff.setEmail(email);
        staff.setPasswordHash(passwordEncoder.encode(req.password()));
        staff.setStatus(StaffStatus.ACTIVE);
        staff.setRoles(Set.of(getOrCreateRole(tenant, "STAFF")));
        staff = staffUserRepository.save(staff);

        VenueStaffAssignment assignment = new VenueStaffAssignment();
        assignment.setVenue(venue);
        assignment.setStaffUser(staff);
        assignment.setActive(true);
        assignment.setAssignedAt(OffsetDateTime.now());
        assignmentRepository.save(assignment);

        return StaffMemberResponse.from(staff, List.of(venue.getId()));
    }

    @Transactional(readOnly = true)
    public Page<StaffMemberResponse> listMembers(UUID tenantId, Pageable pageable) {
        return staffUserRepository.findAllByTenantId(tenantId, pageable)
                .map(s -> StaffMemberResponse.from(s, venueIdsOf(s)));
    }

    @Transactional(readOnly = true)
    public StaffMemberResponse getMember(UUID tenantId, UUID id) {
        StaffUser staff = findForTenant(tenantId, id);
        return StaffMemberResponse.from(staff, venueIdsOf(staff));
    }

    @Transactional
    public StaffMemberResponse updateStatus(UUID tenantId, UUID id, UpdateStaffStatusRequest req) {
        StaffUser staff = findForTenant(tenantId, id);
        if (req.status() == StaffStatus.DISABLED) requireAnotherOwner(tenantId, staff);
        staff.setStatus(req.status());
        if (req.status() == StaffStatus.DISABLED) {
            refreshTokenService.revokeAll(staff.getId()); // log them out everywhere
        }
        return StaffMemberResponse.from(staff, venueIdsOf(staff));
    }

    @Transactional
    public StaffMemberResponse updateRoles(UUID tenantId, UUID id, UpdateStaffRolesRequest req) {
        StaffUser staff = findForTenant(tenantId, id);

        Set<String> requested = req.roles().stream().map(String::toUpperCase).collect(java.util.stream.Collectors.toSet());
        if (!ASSIGNABLE_ROLES.containsAll(requested)) {
            throw new IllegalArgumentException("Roles must be one of " + ASSIGNABLE_ROLES);
        }
        if (!requested.contains("OWNER")) requireAnotherOwner(tenantId, staff);

        Tenant tenant = tenantRepository.getReferenceById(tenantId);
        Set<Role> roles = new HashSet<>();
        for (String name : requested) {
            roles.add(getOrCreateRole(tenant, name));
        }
        staff.setRoles(roles);

        return StaffMemberResponse.from(staff, venueIdsOf(staff));
    }

    @Transactional
    public void deleteMember(UUID tenantId, UUID id) {
        StaffUser staff = findForTenant(tenantId, id);
        requireAnotherOwner(tenantId, staff);
        staff.setStatus(StaffStatus.DISABLED);
        refreshTokenService.revokeAll(staff.getId()); // log them out everywhere
    }

    /**
     * A business must always keep an active owner: otherwise nobody can manage staff, venues or
     * rewards again (only a database edit would fix it). Called before disabling, removing or
     * demoting someone; a no-op unless that person is currently an active owner. Locks the tenant
     * so two owners can't demote each other at the same moment.
     */
    private void requireAnotherOwner(UUID tenantId, StaffUser staff) {
        boolean isActiveOwner = staff.getStatus() == StaffStatus.ACTIVE
                && staff.getRoles().stream().anyMatch(r -> "OWNER".equalsIgnoreCase(r.getName()));
        if (!isActiveOwner) return;
        tenantRepository.findByIdForUpdate(tenantId);
        boolean otherOwner = staffUserRepository.findActiveOwnerIds(tenantId).stream()
                .anyMatch(ownerId -> !ownerId.equals(staff.getId()));
        if (!otherOwner) {
            throw new ConflictException("The business must keep at least one active owner");
        }
    }

    private List<UUID> venueIdsOf(StaffUser staff) {
        return assignmentRepository.findAllByStaffUserIdAndActiveTrue(staff.getId()).stream()
                .map(a -> a.getVenue().getId())
                .toList();
    }

    private Role getOrCreateRole(Tenant tenant, String name) {
        return roleRepository.findByTenantAndName(tenant, name).orElseGet(() -> {
            Role r = new Role();
            r.setTenant(tenant);
            r.setName(name);
            return roleRepository.save(r);
        });
    }

    private StaffUser findForTenant(UUID tenantId, UUID id) {
        return staffUserRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new NotFoundException("Staff member not found"));
    }
}
