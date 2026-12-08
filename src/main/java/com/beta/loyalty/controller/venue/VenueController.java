package com.beta.loyalty.controller.venue;

import com.beta.loyalty.domain.enums.RedemptionStatus;
import com.beta.loyalty.dto.redemption.RedemptionRequestDto;
import com.beta.loyalty.dto.venue.AssignStaffRequest;
import com.beta.loyalty.dto.venue.StaffVenueResponse;
import com.beta.loyalty.dto.venue.UpdateVenueRequest;
import com.beta.loyalty.dto.venue.UpdateVenueStatusRequest;
import com.beta.loyalty.dto.venue.VenueAssignmentResponse;
import com.beta.loyalty.dto.venue.VenueCreateRequest;
import com.beta.loyalty.security.AuthPrincipal;
import com.beta.loyalty.security.CurrentUser;
import com.beta.loyalty.service.redemption.StaffRedemptionService;
import com.beta.loyalty.service.venue.StaffVenueService;
import com.beta.loyalty.service.venue.VenueAssignmentService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

// Owner-only: venue CRUD, staff-venue assignment management, redemption history/analytics.
// Staff's own view of a venue is limited to what StaffReceiptController/StaffRedemptionController
// expose under /api/staff/**.
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/venue/venues")
@PreAuthorize("hasRole('OWNER')")
@Tag(name = "Venue Management", description = "Venue CRUD, staff assignment, and redemption history for owners")
public class VenueController {
    private final StaffVenueService staffVenueService;
    private final VenueAssignmentService venueAssignmentService;
    private final StaffRedemptionService staffRedemptionService;
    private final com.beta.loyalty.service.staff.VenueJoinCodeService joinCodeService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public StaffVenueResponse createVenue(@Valid @RequestBody VenueCreateRequest req) {
        return staffVenueService.createVenue(currentTenantId(), req);
    }

    @GetMapping
    public Page<StaffVenueResponse> listVenues(Pageable pageable) {
        return staffVenueService.listVenues(currentTenantId(), pageable);
    }

    @GetMapping("/{id}")
    public StaffVenueResponse getVenue(@PathVariable UUID id) {
        return staffVenueService.getVenue(currentTenantId(), id);
    }

    @PatchMapping("/{id}")
    public StaffVenueResponse updateVenue(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateVenueRequest req) {

        AuthPrincipal p = CurrentUser.requirePrincipal();
        return staffVenueService.updateVenue(p.userId(), p.tenantId(), id, req);
    }

    @PatchMapping("/{id}/status")
    public StaffVenueResponse updateVenueStatus(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateVenueStatusRequest req) {
        AuthPrincipal p = CurrentUser.requirePrincipal();
        return staffVenueService.updateVenueStatus(p.userId(), p.tenantId(), id, req);
    }

    // Re-runs geocoding from the venue's current address (overrides any manual pin).
    // Useful to retry after a failed auto-geocode, or to discard a bad manual pin.
    @PostMapping("/{id}/geocode")
    public StaffVenueResponse regeocodeVenue(@PathVariable UUID id) {
        AuthPrincipal p = CurrentUser.requirePrincipal();
        return staffVenueService.regeocodeVenue(p.userId(), p.tenantId(), id);
    }

    // --- Image ---
    // Platform admins manage images of any venue (see StaffVenueService), owners only their own.

    @PreAuthorize("hasAnyRole('OWNER', 'PLATFORM_ADMIN')")
    @PostMapping(value = "/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public StaffVenueResponse uploadImage(
            @PathVariable UUID id,
            @RequestParam("file") MultipartFile file) {
        AuthPrincipal p = CurrentUser.requirePrincipal();
        return staffVenueService.uploadImage(p.userId(), p.tenantId(), id, file);
    }

    @PreAuthorize("hasAnyRole('OWNER', 'PLATFORM_ADMIN')")
    @DeleteMapping("/{id}/image")
    public StaffVenueResponse removeImage(@PathVariable UUID id) {
        AuthPrincipal p = CurrentUser.requirePrincipal();
        return staffVenueService.removeImage(p.userId(), p.tenantId(), id);
    }

    // --- Assignments ---
    // Primary staff provisioning (create account + first venue binding) lives under
    // /api/venue/staff (VenueStaffController). These cover binding an *existing* staff
    // account to additional venues, or unbinding one.

    @PostMapping("/{venueId}/assignments")
    @ResponseStatus(HttpStatus.CREATED)
    public VenueAssignmentResponse assignStaff(
            @PathVariable UUID venueId,
            @Valid @RequestBody AssignStaffRequest req) {
        return venueAssignmentService.assign(currentTenantId(), venueId, req);
    }

    @GetMapping("/{venueId}/assignments")
    public List<VenueAssignmentResponse> listAssignments(@PathVariable UUID venueId) {
        return venueAssignmentService.listAssignments(currentTenantId(), venueId);
    }

    @DeleteMapping("/{venueId}/assignments/{staffId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeAssignment(
            @PathVariable UUID venueId,
            @PathVariable UUID staffId) {
        venueAssignmentService.removeAssignment(currentTenantId(), venueId, staffId);
    }

    // --- Staff join code ("Radim u lokalu"): staff send it, the owner approves each request ---

    @GetMapping("/{venueId}/join-code")
    public com.beta.loyalty.dto.venue.VenueJoinCodeResponse joinCode(@PathVariable UUID venueId) {
        return joinCodeService.get(currentTenantId(), venueId);
    }

    @PostMapping("/{venueId}/join-code/regenerate")
    public com.beta.loyalty.dto.venue.VenueJoinCodeResponse regenerateJoinCode(@PathVariable UUID venueId) {
        return joinCodeService.regenerate(currentTenantId(), venueId);
    }

    // --- Redemption history ---

    @GetMapping("/{venueId}/redemptions")
    public Page<RedemptionRequestDto> listRedemptions(
            @PathVariable UUID venueId,
            @RequestParam(required = false) RedemptionStatus status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            Pageable pageable) {
        AuthPrincipal p = CurrentUser.requirePrincipal();
        return staffRedemptionService.getHistory(p.userId(), p.tenantId(), venueId, status, from, to, pageable);
    }

    @GetMapping("/{venueId}/redemptions/{redemptionId}")
    public RedemptionRequestDto getRedemption(
            @PathVariable UUID venueId,
            @PathVariable UUID redemptionId) {
        AuthPrincipal p = CurrentUser.requirePrincipal();
        return staffRedemptionService.getOne(p.userId(), p.tenantId(), venueId, redemptionId);
    }

    private UUID currentTenantId() {
        return CurrentUser.requirePrincipal().tenantId();
    }
}