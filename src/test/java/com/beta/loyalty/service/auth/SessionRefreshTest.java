package com.beta.loyalty.service.auth;

import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.RefreshToken;
import com.beta.loyalty.domain.Role;
import com.beta.loyalty.domain.StaffUser;
import com.beta.loyalty.domain.Tenant;
import com.beta.loyalty.domain.Venue;
import com.beta.loyalty.domain.VenueStaffAssignment;
import com.beta.loyalty.domain.enums.CustomerStatus;
import com.beta.loyalty.domain.enums.StaffStatus;
import com.beta.loyalty.dto.auth.TokenResponse;
import com.beta.loyalty.dto.staff.UpdateStaffStatusRequest;
import com.beta.loyalty.exception.ConflictException;
import com.beta.loyalty.exception.UnauthorizedException;
import com.beta.loyalty.repository.auth.CustomerAuthRepository;
import com.beta.loyalty.repository.auth.CustomerIdentityRepository;
import com.beta.loyalty.repository.auth.RefreshTokenRepository;
import com.beta.loyalty.repository.auth.StaffAuthRepository;
import com.beta.loyalty.repository.staff.RoleRepository;
import com.beta.loyalty.repository.staff.StaffUserRepository;
import com.beta.loyalty.repository.tenant.TenantRepository;
import com.beta.loyalty.repository.venue.VenueRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import com.beta.loyalty.security.AuthProperties;
import com.beta.loyalty.security.UserType;
import com.beta.loyalty.security.apple.AppleIdTokenVerifierService;
import com.beta.loyalty.security.google.GoogleIdTokenVerifierService;
import com.beta.loyalty.security.jwt.JwtProperties;
import com.beta.loyalty.security.jwt.JwtService;
import com.beta.loyalty.service.staff.VenueStaffService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A session (refresh token) must not outlive what the owner changed: a disabled or deleted account
 * can't refresh, and role / venue changes show up in the next token instead of being copied from
 * the token issued at login.
 */
class SessionRefreshTest {

    private CustomerAuthRepository customerRepo;
    private StaffAuthRepository staffRepo;
    private VenueStaffAssignmentRepository assignmentRepository;
    private RefreshTokenService refreshTokenService;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        customerRepo = mock(CustomerAuthRepository.class);
        staffRepo = mock(StaffAuthRepository.class);
        assignmentRepository = mock(VenueStaffAssignmentRepository.class);
        refreshTokenService = mock(RefreshTokenService.class);

        JwtService jwtService = mock(JwtService.class);
        JwtProperties jwtProps = mock(JwtProperties.class);
        when(jwtProps.accessTokenSeconds()).thenReturn(3600L);
        when(jwtProps.refreshTokenSeconds()).thenReturn(2592000L);
        when(jwtService.mintAccessToken(any(), any())).thenReturn("new-access-token");

        RefreshToken fresh = new RefreshToken();
        fresh.setToken(UUID.randomUUID());
        when(refreshTokenService.create(any(), any(UserType.class), any(), any(), any())).thenReturn(fresh);

        authService = new AuthService(customerRepo, staffRepo, assignmentRepository, mock(PasswordEncoder.class),
                jwtService, jwtProps, mock(CustomerIdentityRepository.class), mock(GoogleIdTokenVerifierService.class),
                refreshTokenService, mock(LoginAttemptService.class), mock(AppleIdTokenVerifierService.class),
                new AuthProperties(true, null, null));
    }

    @Nested
    class Customers {

        @Test
        void activeCustomerGetsANewPair() {
            Customer c = customer(CustomerStatus.ACTIVE);
            presented(c.getId(), UserType.CUSTOMER, null, null, "ROLE_CUSTOMER");
            when(customerRepo.findById(c.getId())).thenReturn(Optional.of(c));

            TokenResponse r = authService.refresh("raw");

            assertThat(r.userType()).isEqualTo("CUSTOMER");
            assertThat(r.roles()).containsExactly("ROLE_CUSTOMER");
            verify(refreshTokenService, never()).revokeAll(any());
        }

        @Test
        void disabledCustomerCannotRefreshAndAllSessionsEnd() {
            Customer c = customer(CustomerStatus.DISABLED);
            presented(c.getId(), UserType.CUSTOMER, null, null, "ROLE_CUSTOMER");
            when(customerRepo.findById(c.getId())).thenReturn(Optional.of(c));

            assertThatThrownBy(() -> authService.refresh("raw")).isInstanceOf(UnauthorizedException.class);
            verify(refreshTokenService).revokeAll(c.getId());
        }
    }

    @Nested
    class Staff {

        @Test
        void disabledStaffCannotRefreshAndAllSessionsEnd() {
            UUID venueId = UUID.randomUUID();
            StaffUser s = staff("STAFF", StaffStatus.DISABLED);
            presented(s.getId(), UserType.STAFF, s.getTenant().getId(), venueId, "ROLE_STAFF");
            when(staffRepo.findById(s.getId())).thenReturn(Optional.of(s));

            assertThatThrownBy(() -> authService.refresh("raw")).isInstanceOf(UnauthorizedException.class);
            verify(refreshTokenService).revokeAll(s.getId());
            verify(refreshTokenService, never()).create(any(), any(UserType.class), any(), any(), any());
        }

        @Test
        void deletedStaffCannotRefresh() {
            UUID id = UUID.randomUUID();
            presented(id, UserType.STAFF, UUID.randomUUID(), UUID.randomUUID(), "ROLE_STAFF");
            when(staffRepo.findById(id)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> authService.refresh("raw")).isInstanceOf(UnauthorizedException.class);
            verify(refreshTokenService).revokeAll(id);
        }

        @Test
        void venueChangeShowsUpInTheNextToken() {
            UUID oldVenue = UUID.randomUUID();
            UUID newVenue = UUID.randomUUID();
            StaffUser s = staff("STAFF", StaffStatus.ACTIVE);
            presented(s.getId(), UserType.STAFF, s.getTenant().getId(), oldVenue, "ROLE_STAFF");
            when(staffRepo.findById(s.getId())).thenReturn(Optional.of(s));
            when(assignmentRepository.findAllByStaffUserIdAndActiveTrue(s.getId()))
                    .thenReturn(List.of(assignment(s, newVenue)));

            TokenResponse r = authService.refresh("raw");

            assertThat(r.venueId()).isEqualTo(newVenue);
            assertThat(r.roles()).containsExactly("ROLE_STAFF");
        }

        @Test
        void roleChangeShowsUpInTheNextToken() {
            StaffUser s = staff("OWNER", StaffStatus.ACTIVE); // promoted after login
            presented(s.getId(), UserType.STAFF, s.getTenant().getId(), UUID.randomUUID(), "ROLE_STAFF");
            when(staffRepo.findById(s.getId())).thenReturn(Optional.of(s));

            TokenResponse r = authService.refresh("raw");

            assertThat(r.roles()).containsExactly("ROLE_OWNER");
            assertThat(r.venueId()).isNull(); // owners are tenant-wide
        }

        @Test
        void staffRemovedFromTheirVenueCannotRefresh() {
            StaffUser s = staff("STAFF", StaffStatus.ACTIVE);
            presented(s.getId(), UserType.STAFF, s.getTenant().getId(), UUID.randomUUID(), "ROLE_STAFF");
            when(staffRepo.findById(s.getId())).thenReturn(Optional.of(s));
            when(assignmentRepository.findAllByStaffUserIdAndActiveTrue(s.getId())).thenReturn(List.of());

            assertThatThrownBy(() -> authService.refresh("raw")).isInstanceOf(ConflictException.class);
        }
    }

    @Nested
    class OwnerActions {

        private StaffUserRepository staffUserRepository;
        private VenueStaffService venueStaffService;
        private final UUID tenantId = UUID.randomUUID();

        @BeforeEach
        void setUp() {
            staffUserRepository = mock(StaffUserRepository.class);
            venueStaffService = new VenueStaffService(staffUserRepository, mock(RoleRepository.class),
                    mock(TenantRepository.class), mock(VenueRepository.class), assignmentRepository,
                    mock(PasswordEncoder.class), refreshTokenService);
        }

        @Test
        void disablingAStaffMemberEndsTheirSessions() {
            StaffUser s = staff("STAFF", StaffStatus.ACTIVE);
            when(staffUserRepository.findByIdAndTenantId(s.getId(), tenantId)).thenReturn(Optional.of(s));

            venueStaffService.updateStatus(tenantId, s.getId(), new UpdateStaffStatusRequest(StaffStatus.DISABLED));

            verify(refreshTokenService).revokeAll(s.getId());
        }

        @Test
        void reactivatingDoesNotTouchSessions() {
            StaffUser s = staff("STAFF", StaffStatus.DISABLED);
            when(staffUserRepository.findByIdAndTenantId(s.getId(), tenantId)).thenReturn(Optional.of(s));

            venueStaffService.updateStatus(tenantId, s.getId(), new UpdateStaffStatusRequest(StaffStatus.ACTIVE));

            verify(refreshTokenService, never()).revokeAll(any());
        }

        @Test
        void deletingAStaffMemberEndsTheirSessions() {
            StaffUser s = staff("STAFF", StaffStatus.ACTIVE);
            when(staffUserRepository.findByIdAndTenantId(s.getId(), tenantId)).thenReturn(Optional.of(s));

            venueStaffService.deleteMember(tenantId, s.getId());

            verify(refreshTokenService).revokeAll(s.getId());
        }
    }

    @Nested
    class TokenItself {

        private RefreshTokenRepository repo;
        private RefreshTokenService service;

        @BeforeEach
        void setUp() {
            repo = mock(RefreshTokenRepository.class);
            when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0));
            service = new RefreshTokenService(repo, mock(JwtProperties.class));
        }

        @Test
        void aTokenCanBeUsedOnlyOnce() {
            RefreshToken rt = token(false, OffsetDateTime.now().plusDays(1));
            when(repo.findByToken(rt.getToken())).thenReturn(Optional.of(rt));
            when(repo.markUsed(org.mockito.ArgumentMatchers.eq(rt.getToken()), any())).thenReturn(1);

            assertThat(service.consume(rt.getToken().toString()).isRevoked()).isTrue();
            assertThatThrownBy(() -> service.consume(rt.getToken().toString()))
                    .isInstanceOf(UnauthorizedException.class);
        }

        @Test
        void expiredAndGarbageTokensAreRefused() {
            RefreshToken expired = token(false, OffsetDateTime.now().minusMinutes(1));
            when(repo.findByToken(expired.getToken())).thenReturn(Optional.of(expired));

            assertThatThrownBy(() -> service.consume(expired.getToken().toString()))
                    .isInstanceOf(UnauthorizedException.class);
            assertThatThrownBy(() -> service.consume("not-a-uuid"))
                    .isInstanceOf(UnauthorizedException.class);
        }
    }

    // ---------------------------------------------------------------- helpers

    private void presented(UUID userId, UserType type, UUID tenantId, UUID venueId, String roles) {
        RefreshToken rt = token(true, OffsetDateTime.now().plusDays(1));
        rt.setUserId(userId);
        rt.setUserType(type);
        rt.setTenantId(tenantId);
        rt.setVenueId(venueId);
        rt.setRoles(roles);
        when(refreshTokenService.consume("raw")).thenReturn(rt);
    }

    private static RefreshToken token(boolean revoked, OffsetDateTime expiresAt) {
        RefreshToken rt = new RefreshToken();
        rt.setToken(UUID.randomUUID());
        rt.setRevoked(revoked);
        rt.setExpiresAt(expiresAt);
        return rt;
    }

    private static Customer customer(CustomerStatus status) {
        Customer c = new Customer();
        c.setId(UUID.randomUUID());
        c.setStatus(status);
        return c;
    }

    private static StaffUser staff(String roleName, StaffStatus status) {
        Tenant t = new Tenant();
        t.setId(UUID.randomUUID());
        Role role = new Role();
        role.setName(roleName);
        StaffUser s = new StaffUser();
        s.setId(UUID.randomUUID());
        s.setTenant(t);
        s.setStatus(status);
        s.setRoles(new HashSet<>(Set.of(role)));
        return s;
    }

    private static VenueStaffAssignment assignment(StaffUser staff, UUID venueId) {
        Venue v = new Venue();
        v.setId(venueId);
        VenueStaffAssignment a = new VenueStaffAssignment();
        a.setStaffUser(staff);
        a.setVenue(v);
        a.setActive(true);
        return a;
    }
}
