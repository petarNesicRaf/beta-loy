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
import com.beta.loyalty.exception.ConflictException;
import com.beta.loyalty.exception.ForbiddenException;
import com.beta.loyalty.repository.auth.CustomerAuthRepository;
import com.beta.loyalty.repository.auth.CustomerIdentityRepository;
import com.beta.loyalty.repository.auth.StaffAuthRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import com.beta.loyalty.security.AuthPrincipal;
import com.beta.loyalty.security.AuthProperties;
import com.beta.loyalty.security.UserType;
import com.beta.loyalty.security.apple.AppleIdTokenVerifierService;
import com.beta.loyalty.security.google.GoogleIdTokenVerifierService;
import com.beta.loyalty.security.jwt.JwtProperties;
import com.beta.loyalty.security.jwt.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** One person, two roles: customer (Google/Apple) and staff (approved join request). */
class SwitchRoleTest {

    private CustomerAuthRepository customerRepo;
    private StaffAuthRepository staffRepo;
    private VenueStaffAssignmentRepository assignmentRepo;
    private AuthService authService;
    private RefreshTokenService refreshTokenService;

    private Customer marko;
    private final List<StaffUser> profiles = new ArrayList<>();

    @BeforeEach
    void setUp() {
        customerRepo = mock(CustomerAuthRepository.class);
        staffRepo = mock(StaffAuthRepository.class);
        assignmentRepo = mock(VenueStaffAssignmentRepository.class);
        refreshTokenService = mock(RefreshTokenService.class);
        JwtService jwtService = mock(JwtService.class);
        JwtProperties jwtProps = mock(JwtProperties.class);
        when(jwtService.mintAccessToken(any(), any())).thenReturn("jwt");
        RefreshToken rt = new RefreshToken();
        rt.setToken(UUID.randomUUID());
        when(refreshTokenService.create(any(), any(UserType.class), any(), any(), any())).thenReturn(rt);

        marko = new Customer();
        marko.setId(UUID.randomUUID());
        marko.setStatus(CustomerStatus.ACTIVE);
        marko.setEmail("marko@gmail.com");
        when(customerRepo.findById(marko.getId())).thenReturn(Optional.of(marko));
        when(staffRepo.findAllByCustomer_Id(marko.getId())).thenReturn(profiles);
        when(staffRepo.findById(any())).thenAnswer(inv ->
                profiles.stream().filter(s -> s.getId().equals(inv.getArgument(0))).findFirst());

        authService = new AuthService(customerRepo, staffRepo, assignmentRepo, mock(PasswordEncoder.class),
                jwtService, jwtProps, mock(CustomerIdentityRepository.class), mock(GoogleIdTokenVerifierService.class),
                refreshTokenService, mock(LoginAttemptService.class), mock(AppleIdTokenVerifierService.class),
                new AuthProperties(true, null, null));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void customerWithoutStaffProfileOnlyHasTheCustomerRole() {
        signedInAs(marko.getId(), UserType.CUSTOMER);

        TokenResponse r = authService.switchRole("CUSTOMER", null);

        assertThat(r.availableRoles()).containsExactly("CUSTOMER");
        assertThatThrownBy(() -> authService.switchRole("STAFF", null))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Nemate odobren pristup nijednom lokalu.");
    }

    @Test
    void approvedPersonSwitchesToStaffWithTheirVenueAndBack() {
        UUID venueId = UUID.randomUUID();
        StaffUser s = profile(StaffStatus.ACTIVE, venueId);
        signedInAs(marko.getId(), UserType.CUSTOMER);

        TokenResponse asStaff = authService.switchRole("STAFF", null);

        assertThat(asStaff.userType()).isEqualTo("STAFF");
        assertThat(asStaff.userId()).isEqualTo(s.getId());
        assertThat(asStaff.venueId()).isEqualTo(venueId);
        assertThat(asStaff.roles()).containsExactly("ROLE_STAFF");
        assertThat(asStaff.availableRoles()).containsExactly("STAFF", "CUSTOMER");

        signedInAs(s.getId(), UserType.STAFF);
        TokenResponse asCustomer = authService.switchRole("customer", null);

        assertThat(asCustomer.userType()).isEqualTo("CUSTOMER");
        assertThat(asCustomer.userId()).isEqualTo(marko.getId());
        assertThat(asCustomer.availableRoles()).containsExactly("CUSTOMER", "STAFF");
    }

    @Test
    void disabledOrVenuelessProfileCannotBeUsed() {
        profile(StaffStatus.DISABLED, UUID.randomUUID());
        profile(StaffStatus.ACTIVE, null); // owner removed them from the venue
        signedInAs(marko.getId(), UserType.CUSTOMER);

        assertThatThrownBy(() -> authService.switchRole("STAFF", null)).isInstanceOf(ForbiddenException.class);
        assertThat(authService.switchRole("CUSTOMER", null).availableRoles()).containsExactly("CUSTOMER");
    }

    @Test
    void personInTwoBusinessesMustPickOne() {
        StaffUser a = profile(StaffStatus.ACTIVE, UUID.randomUUID());
        StaffUser b = profile(StaffStatus.ACTIVE, UUID.randomUUID());
        signedInAs(marko.getId(), UserType.CUSTOMER);

        assertThatThrownBy(() -> authService.switchRole("STAFF", null)).isInstanceOf(ConflictException.class);
        assertThat(authService.staffProfiles()).hasSize(2);
        assertThat(authService.switchRole("STAFF", b.getId()).userId()).isEqualTo(b.getId());
        assertThatThrownBy(() -> authService.switchRole("STAFF", UUID.randomUUID()))
                .isInstanceOf(ForbiddenException.class);
        assertThat(a.getId()).isNotEqualTo(b.getId());
    }

    @Test
    void passwordOnlyStaffAccountHasNoCustomerSide() {
        StaffUser pw = profile(StaffStatus.ACTIVE, UUID.randomUUID());
        pw.setCustomer(null);
        signedInAs(pw.getId(), UserType.STAFF);

        assertThatThrownBy(() -> authService.switchRole("CUSTOMER", null))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Ovaj nalog nije povezan sa Google/Apple nalogom.");
    }

    @Test
    void staffSessionEndsWhenThePersonDeletesTheirAccount() {
        StaffUser s = profile(StaffStatus.ACTIVE, UUID.randomUUID());
        RefreshToken stored = new RefreshToken();
        stored.setUserId(s.getId());
        stored.setUserType(UserType.STAFF);
        when(refreshTokenService.consume("rt")).thenReturn(stored);

        assertThat(authService.refresh("rt").userId()).isEqualTo(s.getId()); // still fine

        marko.setStatus(CustomerStatus.DISABLED);                              // account deleted
        assertThatThrownBy(() -> authService.refresh("rt"))
                .isInstanceOf(com.beta.loyalty.exception.UnauthorizedException.class);
        org.mockito.Mockito.verify(refreshTokenService).revokeAll(s.getId());
    }

    @Test
    void staffWithTwoVenuesIsNotOfferedARoleThatWouldFail() {
        StaffUser s = profile(StaffStatus.ACTIVE, UUID.randomUUID());
        Venue second = new Venue();
        second.setId(UUID.randomUUID());
        VenueStaffAssignment extra = new VenueStaffAssignment();
        extra.setVenue(second);
        extra.setStaffUser(s);
        extra.setActive(true);
        List<VenueStaffAssignment> both = new ArrayList<>(assignmentRepo.findAllByStaffUserIdAndActiveTrue(s.getId()));
        both.add(extra);
        when(assignmentRepo.findAllByStaffUserIdAndActiveTrue(s.getId())).thenReturn(both);
        signedInAs(marko.getId(), UserType.CUSTOMER);

        assertThat(authService.switchRole("CUSTOMER", null).availableRoles()).containsExactly("CUSTOMER");
        assertThat(authService.staffProfiles()).isEmpty();
    }

    // ---------------------------------------------------------------- helpers

    private StaffUser profile(StaffStatus status, UUID venueId) {
        Tenant t = new Tenant();
        t.setId(UUID.randomUUID());
        Role role = new Role();
        role.setName("STAFF");
        StaffUser s = new StaffUser();
        s.setId(UUID.randomUUID());
        s.setTenant(t);
        s.setCustomer(marko);
        s.setStatus(status);
        s.setRoles(new HashSet<>(Set.of(role)));
        profiles.add(s);

        List<VenueStaffAssignment> as = new ArrayList<>();
        if (venueId != null) {
            Venue v = new Venue();
            v.setId(venueId);
            v.setName("Lokal");
            VenueStaffAssignment a = new VenueStaffAssignment();
            a.setVenue(v);
            a.setStaffUser(s);
            a.setActive(true);
            as.add(a);
        }
        when(assignmentRepo.findAllByStaffUserIdAndActiveTrue(s.getId())).thenReturn(as);
        return s;
    }

    private static void signedInAs(UUID userId, UserType type) {
        var principal = new AuthPrincipal(userId, type, null, null);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }
}
