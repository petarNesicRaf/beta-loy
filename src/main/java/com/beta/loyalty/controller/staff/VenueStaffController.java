package com.beta.loyalty.controller.staff;

import com.beta.loyalty.dto.staff.CreateStaffRequest;
import com.beta.loyalty.dto.staff.StaffMemberResponse;
import com.beta.loyalty.dto.staff.UpdateStaffRolesRequest;
import com.beta.loyalty.dto.staff.UpdateStaffStatusRequest;
import com.beta.loyalty.security.CurrentUser;
import com.beta.loyalty.service.staff.VenueStaffService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

// Owner-only: provisioning and management of staff accounts. Staff are individual logins
// (own userId, own audit trail) bound to a venue at creation - not a shared venue login.
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/venue/staff")
@PreAuthorize("hasRole('OWNER')")
@Tag(name = "Venue Staff", description = "Staff account provisioning and management within a tenant")
public class VenueStaffController {
    private final VenueStaffService venueStaffService;
    private final com.beta.loyalty.service.staff.StaffJoinService staffJoinService;

    // --- Join requests: people who sent the venue's join code, waiting for the owner ---

    @GetMapping("/requests")
    public org.springframework.data.domain.Page<com.beta.loyalty.dto.staff.StaffJoinRequestResponse> joinRequests(
            @RequestParam(required = false) UUID venueId,
            @RequestParam(required = false) com.beta.loyalty.domain.enums.StaffJoinRequestStatus status,
            org.springframework.data.domain.Pageable pageable) {
        return staffJoinService.listForOwner(currentTenantId(), venueId, status, pageable);
    }

    @PostMapping("/requests/{requestId}/approve")
    public com.beta.loyalty.dto.staff.StaffJoinRequestResponse approveJoinRequest(@PathVariable UUID requestId) {
        var p = CurrentUser.requirePrincipal();
        return staffJoinService.approve(p.userId(), p.tenantId(), requestId);
    }

    @PostMapping("/requests/{requestId}/reject")
    public com.beta.loyalty.dto.staff.StaffJoinRequestResponse rejectJoinRequest(@PathVariable UUID requestId) {
        var p = CurrentUser.requirePrincipal();
        return staffJoinService.reject(p.userId(), p.tenantId(), requestId);
    }

    // --- Accounts ---

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public StaffMemberResponse create(@Valid @RequestBody CreateStaffRequest req) {
        return venueStaffService.createStaff(currentTenantId(), req);
    }

    @GetMapping
    public Page<StaffMemberResponse> listMembers(Pageable pageable) {
        return venueStaffService.listMembers(currentTenantId(), pageable);
    }

    @GetMapping("/{id}")
    public StaffMemberResponse getMember(@PathVariable UUID id) {
        return venueStaffService.getMember(currentTenantId(), id);
    }

    @PatchMapping("/{id}/status")
    public StaffMemberResponse updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateStaffStatusRequest req) {
        return venueStaffService.updateStatus(currentTenantId(), id, req);
    }

    @PutMapping("/{id}/roles")
    public StaffMemberResponse updateRoles(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateStaffRolesRequest req) {
        return venueStaffService.updateRoles(currentTenantId(), id, req);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMember(@PathVariable UUID id) {
        venueStaffService.deleteMember(currentTenantId(), id);
    }

    private UUID currentTenantId() {
        return CurrentUser.requirePrincipal().tenantId();
    }
}
