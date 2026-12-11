package com.beta.loyalty.service;

import com.beta.loyalty.domain.*;
import com.beta.loyalty.domain.enums.*;
import com.beta.loyalty.dto.staff.UpdateStaffRolesRequest;
import com.beta.loyalty.dto.staff.UpdateStaffStatusRequest;
import com.beta.loyalty.exception.ConflictException;
import com.beta.loyalty.repository.auth.CustomerAuthRepository;
import com.beta.loyalty.repository.points.PointsAccountRepository;
import com.beta.loyalty.repository.points.PointsLedgerEntryRepository;
import com.beta.loyalty.repository.receipt.ReceiptClaimRepository;
import com.beta.loyalty.repository.receipt.ReceiptRepository;
import com.beta.loyalty.repository.staff.RoleRepository;
import com.beta.loyalty.repository.staff.StaffUserRepository;
import com.beta.loyalty.repository.tenant.TenantRepository;
import com.beta.loyalty.repository.venue.VenueRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import com.beta.loyalty.security.AuthPrincipal;
import com.beta.loyalty.security.UserType;
import com.beta.loyalty.service.auth.RefreshTokenService;
import com.beta.loyalty.service.points.PointsService;
import com.beta.loyalty.service.receipt.StaffReceiptService;
import com.beta.loyalty.service.staff.VenueStaffService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Fixes from the third whole-project review. */
class ReviewRound3Test {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    // ---------------------------------------------------------------- points

    @Nested
    class Points {
        PointsAccountRepository accounts = mock(PointsAccountRepository.class);
        PointsLedgerEntryRepository ledger = mock(PointsLedgerEntryRepository.class);
        PointsService service = new PointsService(accounts, ledger, mock(CustomerAuthRepository.class), mock(VenueRepository.class));

        Customer customer = withId(new Customer());
        Venue venue = withId(new Venue());

        PointsAccount account(long balance) {
            PointsAccount a = new PointsAccount();
            a.setCustomer(customer);
            a.setVenue(venue);
            a.setCurrentBalance(balance);
            when(accounts.findForUpdate(customer.getId(), venue.getId())).thenReturn(Optional.of(a));
            return a;
        }

        PointsLedgerEntry credit(long points) {
            PointsLedgerEntry e = new PointsLedgerEntry();
            e.setCustomer(customer);
            e.setVenue(venue);
            e.setPointsDelta(points);
            e.setSourceType(LedgerSourceType.RECEIPT_CLAIM);
            e.setSourceId(UUID.randomUUID());
            e.setTenantId(UUID.randomUUID());
            return e;
        }

        @Test
        void reverseEarn_takesBackTheCredit() {
            PointsAccount a = account(150);
            assertThat(service.reverseEarn(credit(100))).isEqualTo(100);
            assertThat(a.getCurrentBalance()).isEqualTo(50);
            verify(ledger).save(argThat(e -> e.getPointsDelta() == -100 && e.getSourceType() == LedgerSourceType.MANUAL_ADJUSTMENT));
        }

        @Test
        void reverseEarn_neverGoesBelowZero_whenPointsWereAlreadySpent() {
            PointsAccount a = account(30);
            assertThat(service.reverseEarn(credit(100))).isEqualTo(30);
            assertThat(a.getCurrentBalance()).isZero();
        }

        @Test
        void reverseEarn_isIdempotent() {
            PointsAccount a = account(150);
            when(ledger.existsBySourceTypeAndSourceIdAndCustomerId(eq(LedgerSourceType.MANUAL_ADJUSTMENT), any(), any()))
                    .thenReturn(true);
            assertThat(service.reverseEarn(credit(100))).isZero();
            assertThat(a.getCurrentBalance()).isEqualTo(150);
        }

        @Test
        void debitRetry_afterBalanceWasSpent_isANoOp_notInsufficientPoints() {
            account(0);
            UUID requestId = UUID.randomUUID();
            when(ledger.existsBySourceTypeAndSourceIdAndCustomerId(LedgerSourceType.REDEMPTION_REQUEST, requestId, customer.getId()))
                    .thenReturn(true);
            assertThatCode(() -> service.debitForRedemption(UUID.randomUUID(), customer.getId(), venue.getId(), requestId, 100))
                    .doesNotThrowAnyException();
            verify(ledger, never()).save(any());
        }
    }

    // ---------------------------------------------------------------- void receipt

    @Test
    void voidingAReceipt_takesBackThePointsItPaid() {
        ReceiptRepository receipts = mock(ReceiptRepository.class);
        VenueStaffAssignmentRepository assignments = mock(VenueStaffAssignmentRepository.class);
        ReceiptClaimRepository claims = mock(ReceiptClaimRepository.class);
        PointsLedgerEntryRepository ledger = mock(PointsLedgerEntryRepository.class);
        PointsService points = mock(PointsService.class);
        StaffReceiptService service = new StaffReceiptService(receipts, assignments, claims, ledger, points);

        UUID staffId = UUID.randomUUID(), tenantId = UUID.randomUUID();
        Venue venue = withId(new Venue());
        Receipt receipt = withId(new Receipt());
        receipt.setVenue(venue);
        receipt.setStatus(ReceiptStatus.VALID);
        ReceiptClaim claim = withId(new ReceiptClaim());
        claim.setReceipt(receipt);
        claim.setStatus(ReceiptClaimStatus.FINALIZED);

        when(receipts.findByIdAndTenantId(receipt.getId(), tenantId)).thenReturn(Optional.of(receipt));
        when(assignments.isAssignedOrOwner(staffId, venue.getId())).thenReturn(true);
        when(receipts.save(any())).thenAnswer(i -> i.getArgument(0));
        when(claims.findByReceipt_Id(receipt.getId())).thenReturn(Optional.of(claim));
        when(claims.findByIdForUpdate(claim.getId())).thenReturn(Optional.of(claim));
        PointsLedgerEntry credit = new PointsLedgerEntry();
        credit.setPointsDelta(100);
        when(ledger.findAllBySourceTypeAndSourceIdIn(eq(LedgerSourceType.RECEIPT_CLAIM), any())).thenReturn(List.of(credit));
        when(points.reverseEarn(credit)).thenReturn(60L); // 40 already spent

        var res = service.voidReceipt(staffId, tenantId, receipt.getId());

        assertThat(res.status()).isEqualTo(ReceiptStatus.VOID);
        assertThat(res.pointsReversed()).isEqualTo(60);
        assertThat(res.pointsNotReversed()).isEqualTo(40);
        assertThat(claim.getStatus()).isEqualTo(ReceiptClaimStatus.REJECTED);
    }

    // ---------------------------------------------------------------- owners

    @Nested
    class LastOwner {
        StaffUserRepository staffRepo = mock(StaffUserRepository.class);
        RoleRepository roleRepo = mock(RoleRepository.class);
        TenantRepository tenantRepo = mock(TenantRepository.class);
        VenueStaffService service = new VenueStaffService(staffRepo, roleRepo, tenantRepo, mock(VenueRepository.class),
                mock(VenueStaffAssignmentRepository.class), mock(PasswordEncoder.class), mock(RefreshTokenService.class));
        UUID tenantId = UUID.randomUUID();

        StaffUser owner() {
            StaffUser s = withId(new StaffUser());
            Role r = new Role();
            r.setName("OWNER");
            s.getRoles().add(r);
            s.setStatus(StaffStatus.ACTIVE);
            when(staffRepo.findByIdAndTenantId(s.getId(), tenantId)).thenReturn(Optional.of(s));
            return s;
        }

        @Test
        void theOnlyOwnerCannotBeDisabledDemotedOrRemoved() {
            StaffUser only = owner();
            when(staffRepo.findActiveOwnerIds(tenantId)).thenReturn(List.of(only.getId()));

            assertThatThrownBy(() -> service.updateStatus(tenantId, only.getId(), new UpdateStaffStatusRequest(StaffStatus.DISABLED)))
                    .isInstanceOf(ConflictException.class);
            assertThatThrownBy(() -> service.updateRoles(tenantId, only.getId(), new UpdateStaffRolesRequest(Set.of("STAFF"))))
                    .isInstanceOf(ConflictException.class);
            assertThatThrownBy(() -> service.deleteMember(tenantId, only.getId()))
                    .isInstanceOf(ConflictException.class);
            assertThat(only.getStatus()).isEqualTo(StaffStatus.ACTIVE);
        }

        @Test
        void anOwnerCanBeDisabled_whenAnotherOwnerRemains() {
            StaffUser a = owner();
            when(staffRepo.findActiveOwnerIds(tenantId)).thenReturn(List.of(a.getId(), UUID.randomUUID()));
            service.updateStatus(tenantId, a.getId(), new UpdateStaffStatusRequest(StaffStatus.DISABLED));
            assertThat(a.getStatus()).isEqualTo(StaffStatus.DISABLED);
        }
    }

    @Test
    void ownerMayActAtAnyVenueOfTheirBusiness_withoutAnAssignment() {
        VenueStaffAssignmentRepository repo = mock(VenueStaffAssignmentRepository.class);
        when(repo.isAssignedOrOwner(any(), any())).thenCallRealMethod();
        UUID ownerId = UUID.randomUUID(), tenantId = UUID.randomUUID(), venueId = UUID.randomUUID();
        when(repo.existsVenueInTenant(venueId, tenantId)).thenReturn(true);

        signIn(ownerId, tenantId, "ROLE_OWNER");
        assertThat(repo.isAssignedOrOwner(ownerId, venueId)).isTrue();
        assertThat(repo.isAssignedOrOwner(ownerId, UUID.randomUUID())).isFalse(); // other business's venue

        signIn(ownerId, tenantId, "ROLE_STAFF"); // plain staff: assignment required
        assertThat(repo.isAssignedOrOwner(ownerId, venueId)).isFalse();
    }

    // ---------------------------------------------------------------- helpers

    private static void signIn(UUID userId, UUID tenantId, String authority) {
        var principal = new AuthPrincipal(userId, UserType.STAFF, tenantId, null);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of(new SimpleGrantedAuthority(authority))));
    }

    private static <T extends BaseEntity> T withId(T e) {
        e.setId(UUID.randomUUID());
        return e;
    }
}
