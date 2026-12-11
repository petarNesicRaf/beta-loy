package com.beta.loyalty.security;

import com.beta.loyalty.dto.staff.CreateStaffRequest;
import com.beta.loyalty.exception.ForbiddenException;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.repository.receipt.ReceiptRepository;
import com.beta.loyalty.repository.staff.RoleRepository;
import com.beta.loyalty.repository.staff.StaffUserRepository;
import com.beta.loyalty.repository.tenant.TenantRepository;
import com.beta.loyalty.repository.venue.VenueRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import com.beta.loyalty.service.receipt.StaffReceiptService;
import com.beta.loyalty.service.staff.VenueStaffService;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Role (@PreAuthorize/RoleHierarchy, see RoleAndTenantAuthorizationTest) and tenant/venue
 * scoping are two independent gates - a request must pass both. These tests exercise the
 * tenant/venue gate directly at the service layer, where it actually lives
 * (VenueStaffAssignmentRepository.existsByStaffUserIdAndVenueIdAndActiveTrue / *ByTenantId
 * repository lookups). The check is identical code regardless of whether the caller reached
 * it as STAFF or OWNER, so proving it holds here proves it for both roles.
 */
class TenantIsolationTest {

    @Test
    void staffSharedService_rejectsAccessToAVenueTheCallerIsNotAssignedTo() {
        // StaffReceiptService backs GET /api/staff/receipts, reachable by both STAFF and
        // OWNER tokens (OWNER inherits STAFF via the role hierarchy) - the assignment check
        // is what actually stops a staff member (or an owner acting outside their own
        // venue/tenant) from reading another venue's receipts.
        ReceiptRepository receiptRepository = mock(ReceiptRepository.class);
        VenueStaffAssignmentRepository assignmentRepository = mock(VenueStaffAssignmentRepository.class);
        when(assignmentRepository.isAssignedOrOwner(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenCallRealMethod();
        StaffReceiptService service = new StaffReceiptService(receiptRepository, assignmentRepository,
                mock(com.beta.loyalty.repository.receipt.ReceiptClaimRepository.class),
                mock(com.beta.loyalty.repository.points.PointsLedgerEntryRepository.class),
                mock(com.beta.loyalty.service.points.PointsService.class));

        UUID staffUserId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        UUID foreignVenueId = UUID.randomUUID();

        when(assignmentRepository.existsByStaffUserIdAndVenueIdAndActiveTrue(staffUserId, foreignVenueId))
                .thenReturn(false);

        assertThatThrownBy(() ->
                service.listReceipts(staffUserId, tenantId, foreignVenueId, PageRequest.of(0, 10)))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void ownerOnlyService_cannotProvisionStaffForAVenueOutsideTheirTenant() {
        // VenueStaffService backs POST /api/venue/staff (hasRole('OWNER')). Even though the
        // role gate passes, an owner from tenant A must not be able to bind a staff account
        // to tenant B's venue just by guessing/reusing its id.
        StaffUserRepository staffUserRepository = mock(StaffUserRepository.class);
        RoleRepository roleRepository = mock(RoleRepository.class);
        TenantRepository tenantRepository = mock(TenantRepository.class);
        VenueRepository venueRepository = mock(VenueRepository.class);
        VenueStaffAssignmentRepository assignmentRepository = mock(VenueStaffAssignmentRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        VenueStaffService service = new VenueStaffService(
                staffUserRepository, roleRepository, tenantRepository, venueRepository,
                assignmentRepository, passwordEncoder, mock(com.beta.loyalty.service.auth.RefreshTokenService.class));

        UUID callerTenantId = UUID.randomUUID();
        UUID foreignVenueId = UUID.randomUUID();
        CreateStaffRequest req = new CreateStaffRequest("cashier@example.com", "Password123!", foreignVenueId);

        when(staffUserRepository.existsByEmailAndTenantId(req.email(), callerTenantId)).thenReturn(false);
        // The venue exists, just not under this tenant - findByIdAndTenantId correctly finds nothing.
        when(venueRepository.findByIdAndTenantId(foreignVenueId, callerTenantId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.createStaff(callerTenantId, req))
                .isInstanceOf(NotFoundException.class);

        verify(staffUserRepository, never()).save(any());
    }

    @Test
    void ownerOnlyService_cannotManageAStaffAccountFromAnotherTenant() {
        StaffUserRepository staffUserRepository = mock(StaffUserRepository.class);
        RoleRepository roleRepository = mock(RoleRepository.class);
        TenantRepository tenantRepository = mock(TenantRepository.class);
        VenueRepository venueRepository = mock(VenueRepository.class);
        VenueStaffAssignmentRepository assignmentRepository = mock(VenueStaffAssignmentRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        VenueStaffService service = new VenueStaffService(
                staffUserRepository, roleRepository, tenantRepository, venueRepository,
                assignmentRepository, passwordEncoder, mock(com.beta.loyalty.service.auth.RefreshTokenService.class));

        UUID callerTenantId = UUID.randomUUID();
        UUID foreignStaffId = UUID.randomUUID();

        // Staff member exists, just under a different tenant - scoped lookup finds nothing.
        when(staffUserRepository.findByIdAndTenantId(foreignStaffId, callerTenantId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getMember(callerTenantId, foreignStaffId))
                .isInstanceOf(NotFoundException.class);
    }
}
