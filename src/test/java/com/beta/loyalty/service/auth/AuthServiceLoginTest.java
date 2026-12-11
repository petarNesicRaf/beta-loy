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
import com.beta.loyalty.domain.CustomerIdentity;
import com.beta.loyalty.dto.auth.AppleLoginRequest;
import com.beta.loyalty.dto.auth.GoogleLoginRequest;
import com.beta.loyalty.dto.auth.LoginRequest;
import com.beta.loyalty.dto.auth.RegisterRequest;
import com.beta.loyalty.dto.auth.TokenResponse;
import com.beta.loyalty.exception.ConflictException;
import com.beta.loyalty.exception.ForbiddenException;
import com.beta.loyalty.exception.UnauthorizedException;
import com.beta.loyalty.repository.auth.CustomerAuthRepository;
import com.beta.loyalty.repository.auth.CustomerIdentityRepository;
import com.beta.loyalty.repository.auth.StaffAuthRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import com.beta.loyalty.security.AuthProperties;
import com.beta.loyalty.security.OauthProvider;
import com.beta.loyalty.security.UserType;
import com.beta.loyalty.security.VerifiedOidcUser;
import com.beta.loyalty.security.apple.AppleIdTokenVerifierService;
import com.beta.loyalty.security.google.GoogleIdTokenVerifierService;
import com.beta.loyalty.security.jwt.JwtProperties;
import com.beta.loyalty.security.jwt.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context) for the new classic-auth surface: register cannot
 * produce anything but ROLE_CUSTOMER, the unified login resolves role/venue purely from
 * provisioning records, and staff shadows a same-email customer rather than falling through.
 * See RoleAndTenantAuthorizationTest / TenantIsolationTest for the role-gate and IDOR checks
 * these tokens are eventually checked against.
 */
class AuthServiceLoginTest {

    private CustomerAuthRepository customerRepo;
    private StaffAuthRepository staffRepo;
    private VenueStaffAssignmentRepository assignmentRepository;
    private PasswordEncoder passwordEncoder;
    private RefreshTokenService refreshTokenService;
    private LoginAttemptService loginAttemptService;
    private CustomerIdentityRepository customerIdentityRepository;
    private AppleIdTokenVerifierService appleIdTokenVerifierService;
    private JwtService jwtService;
    private JwtProperties jwtProps;
    private GoogleIdTokenVerifierService googleIdTokenVerifierService;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        customerRepo = mock(CustomerAuthRepository.class);
        staffRepo = mock(StaffAuthRepository.class);
        assignmentRepository = mock(VenueStaffAssignmentRepository.class);
        passwordEncoder = mock(PasswordEncoder.class);
        jwtService = mock(JwtService.class);
        jwtProps = mock(JwtProperties.class);
        customerIdentityRepository = mock(CustomerIdentityRepository.class);
        googleIdTokenVerifierService = mock(GoogleIdTokenVerifierService.class);
        appleIdTokenVerifierService = mock(AppleIdTokenVerifierService.class);
        refreshTokenService = mock(RefreshTokenService.class);
        loginAttemptService = mock(LoginAttemptService.class);

        when(jwtProps.accessTokenSeconds()).thenReturn(3600L);
        when(jwtProps.refreshTokenSeconds()).thenReturn(2592000L);
        when(jwtService.mintAccessToken(any(), any())).thenReturn("mock-jwt-token");

        RefreshToken mockRt = new RefreshToken();
        mockRt.setToken(UUID.randomUUID());
        when(refreshTokenService.create(any(), any(UserType.class), any(), any(), any())).thenReturn(mockRt);

        authService = authServiceWith(new AuthProperties(true, null, null));
    }

    private AuthService authServiceWith(AuthProperties authProperties) {
        return new AuthService(customerRepo, staffRepo, assignmentRepository, passwordEncoder,
                jwtService, jwtProps, customerIdentityRepository, googleIdTokenVerifierService, refreshTokenService,
                loginAttemptService, appleIdTokenVerifierService, authProperties);
    }

    // --- register: always customer ---

    @Test
    void registerCreatesCustomerWithRoleCustomerOnly() {
        RegisterRequest req = new RegisterRequest("new@example.com", "newuser", "Password123!");
        when(customerRepo.existsByEmailIgnoreCase(req.email())).thenReturn(false);
        when(customerRepo.existsByUsernameIgnoreCase(req.username())).thenReturn(false);
        when(passwordEncoder.encode(req.password())).thenReturn("hashed");
        when(customerRepo.save(any(Customer.class))).thenAnswer(inv -> {
            Customer c = inv.getArgument(0);
            c.setId(UUID.randomUUID());
            return c;
        });

        TokenResponse resp = authService.register(req);

        assertThat(resp.userType()).isEqualTo("CUSTOMER");
        assertThat(resp.roles()).containsExactly("ROLE_CUSTOMER");
        assertThat(resp.tenantId()).isNull();
        assertThat(resp.venueId()).isNull();

        verify(customerRepo).save(any(Customer.class));
        // RegisterRequest structurally has no role/tenant/venue field - nothing to even
        // attempt to make this a staff account. staffRepo is never touched by register().
        verify(staffRepo, never()).save(any());
    }

    @Test
    void registerRejectsDuplicateEmail() {
        RegisterRequest req = new RegisterRequest("taken@example.com", "someone", "Password123!");
        when(customerRepo.existsByEmailIgnoreCase(req.email())).thenReturn(true);

        assertThatThrownBy(() -> authService.register(req)).isInstanceOf(ConflictException.class);
        verify(customerRepo, never()).save(any());
    }

    @Test
    void registerRejectsDuplicateUsername() {
        RegisterRequest req = new RegisterRequest("fresh@example.com", "taken", "Password123!");
        when(customerRepo.existsByEmailIgnoreCase(req.email())).thenReturn(false);
        when(customerRepo.existsByUsernameIgnoreCase(req.username())).thenReturn(true);

        assertThatThrownBy(() -> authService.register(req)).isInstanceOf(ConflictException.class);
        verify(customerRepo, never()).save(any());
    }

    // --- unified login: role resolved from provisioning, never declared by the caller ---

    @Test
    void unifiedLogin_resolvesCustomer_whenNoStaffAccountExists() {
        Customer customer = customer("alice@example.com", "hashed");
        when(staffRepo.findByEmailIgnoreCase("alice@example.com")).thenReturn(Optional.empty());
        when(customerRepo.findAllByEmailIgnoreCase("alice@example.com")).thenReturn(java.util.List.of(customer));
        when(passwordEncoder.matches("secret", "hashed")).thenReturn(true);

        TokenResponse resp = authService.login(new LoginRequest("alice@example.com", "secret"));

        assertThat(resp.userType()).isEqualTo("CUSTOMER");
        assertThat(resp.roles()).containsExactly("ROLE_CUSTOMER");
    }

    @Test
    void unifiedLogin_resolvesStaff_andEmbedsSingleActiveVenue() {
        Tenant tenant = tenant();
        StaffUser staff = staffUser(tenant, "cashier@venue.com", "hashed", "STAFF");
        UUID venueId = UUID.randomUUID();

        when(staffRepo.findByEmailIgnoreCase("cashier@venue.com")).thenReturn(Optional.of(staff));
        when(passwordEncoder.matches("secret", "hashed")).thenReturn(true);
        when(assignmentRepository.findAllByStaffUserIdAndActiveTrue(staff.getId()))
                .thenReturn(List.of(assignment(staff, venueId)));

        TokenResponse resp = authService.login(new LoginRequest("cashier@venue.com", "secret"));

        assertThat(resp.userType()).isEqualTo("STAFF");
        assertThat(resp.roles()).containsExactly("ROLE_STAFF");
        assertThat(resp.tenantId()).isEqualTo(tenant.getId());
        assertThat(resp.venueId()).isEqualTo(venueId);
    }

    @Test
    void unifiedLogin_resolvesOwner_withNoVenueClaim() {
        Tenant tenant = tenant();
        StaffUser owner = staffUser(tenant, "owner@venue.com", "hashed", "OWNER");

        when(staffRepo.findByEmailIgnoreCase("owner@venue.com")).thenReturn(Optional.of(owner));
        when(passwordEncoder.matches("secret", "hashed")).thenReturn(true);

        TokenResponse resp = authService.login(new LoginRequest("owner@venue.com", "secret"));

        assertThat(resp.roles()).containsExactly("ROLE_OWNER");
        assertThat(resp.tenantId()).isEqualTo(tenant.getId());
        assertThat(resp.venueId()).isNull(); // owners act tenant-wide, not scoped to one venue
        // Owner is never venue-resolved even though VenueStaffAssignment rows may exist for them.
        verify(assignmentRepository, never()).findAllByStaffUserIdAndActiveTrue(any());
    }

    @Test
    void unifiedLogin_resolvesPlatformAdmin_withoutVenueAssignment() {
        Tenant platform = tenant();
        StaffUser admin = staffUser(platform, "admin@loyalty.platform", "hashed", "PLATFORM_ADMIN");

        when(staffRepo.findByEmailIgnoreCase("admin@loyalty.platform")).thenReturn(Optional.of(admin));
        when(passwordEncoder.matches("secret", "hashed")).thenReturn(true);

        TokenResponse resp = authService.login(new LoginRequest("admin@loyalty.platform", "secret"));

        assertThat(resp.roles()).containsExactly("ROLE_PLATFORM_ADMIN");
        assertThat(resp.tenantId()).isEqualTo(platform.getId());
        assertThat(resp.venueId()).isNull();
        verify(assignmentRepository, never()).findAllByStaffUserIdAndActiveTrue(any());
    }

    @Test
    void unifiedLogin_staffShadowsCustomerWithSameEmail_doesNotFallThroughOnWrongPassword() {
        StaffUser staff = staffUser(tenant(), "shared@example.com", "staff-hash", "STAFF");
        when(staffRepo.findByEmailIgnoreCase("shared@example.com")).thenReturn(Optional.of(staff));
        when(passwordEncoder.matches("customers-password", "staff-hash")).thenReturn(false);

        assertThatThrownBy(() ->
                authService.login(new LoginRequest("shared@example.com", "customers-password")))
                .isInstanceOf(UnauthorizedException.class);

        // Never even looked at the customer table - a staff row for this email shadows it entirely.
        verify(customerRepo, never()).findAllByEmailIgnoreCase(any());
    }

    @Test
    void staffLogin_failsClearly_whenNoActiveVenueAssignment() {
        StaffUser staff = staffUser(tenant(), "orphan@venue.com", "hashed", "STAFF");
        when(staffRepo.findByEmailIgnoreCase("orphan@venue.com")).thenReturn(Optional.of(staff));
        when(passwordEncoder.matches("secret", "hashed")).thenReturn(true);
        when(assignmentRepository.findAllByStaffUserIdAndActiveTrue(staff.getId())).thenReturn(List.of());

        assertThatThrownBy(() -> authService.login(new LoginRequest("orphan@venue.com", "secret")))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void staffLogin_failsClearly_whenAssignedToMultipleVenues() {
        StaffUser staff = staffUser(tenant(), "multi@venue.com", "hashed", "STAFF");
        when(staffRepo.findByEmailIgnoreCase("multi@venue.com")).thenReturn(Optional.of(staff));
        when(passwordEncoder.matches("secret", "hashed")).thenReturn(true);
        when(assignmentRepository.findAllByStaffUserIdAndActiveTrue(staff.getId()))
                .thenReturn(List.of(assignment(staff, UUID.randomUUID()), assignment(staff, UUID.randomUUID())));

        assertThatThrownBy(() -> authService.login(new LoginRequest("multi@venue.com", "secret")))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void staffLogin_rejectsDisabledAccount() {
        StaffUser staff = staffUser(tenant(), "gone@venue.com", "hashed", "STAFF");
        staff.setStatus(StaffStatus.DISABLED);
        when(staffRepo.findByEmailIgnoreCase("gone@venue.com")).thenReturn(Optional.of(staff));

        // wrong password: same answer as for any wrong password, nothing about "disabled"
        assertThatThrownBy(() -> authService.login(new LoginRequest("gone@venue.com", "wrong")))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid credentials");
        // right password: now it may say why
        when(passwordEncoder.matches("secret", "hashed")).thenReturn(true);
        assertThatThrownBy(() -> authService.login(new LoginRequest("gone@venue.com", "secret")))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Staff user is disabled");
    }

    @Test
    void staffLogin_unknownEmailLooksLikeAWrongPassword() {
        when(staffRepo.findByEmailIgnoreCase("nobody@venue.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.staffLogin(new LoginRequest("nobody@venue.com", "x")))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid credentials");
    }

    @Test
    void passwordLoginPicksThePasswordAccountWhenAGoogleAccountHasTheSameEmail() {
        Customer google = customer("ana@x.rs", null);
        Customer password = customer("ana@x.rs", "hashed");
        when(staffRepo.findByEmailIgnoreCase("ana@x.rs")).thenReturn(Optional.empty());
        when(customerRepo.findAllByEmailIgnoreCase("ana@x.rs")).thenReturn(java.util.List.of(google, password));
        when(passwordEncoder.matches("secret", "hashed")).thenReturn(true);

        assertThat(authService.login(new LoginRequest("ana@x.rs", "secret")).userId()).isEqualTo(password.getId());
    }

    // --- fixtures ---

    private Tenant tenant() {
        Tenant t = new Tenant();
        t.setId(UUID.randomUUID());
        return t;
    }

    private Customer customer(String email, String passwordHash) {
        Customer c = new Customer();
        c.setId(UUID.randomUUID());
        c.setEmail(email);
        c.setPasswordHash(passwordHash);
        c.setStatus(CustomerStatus.ACTIVE);
        return c;
    }

    private StaffUser staffUser(Tenant tenant, String email, String passwordHash, String roleName) {
        Role role = mock(Role.class);
        when(role.getName()).thenReturn(roleName);

        StaffUser s = new StaffUser();
        s.setId(UUID.randomUUID());
        s.setTenant(tenant);
        s.setEmail(email);
        s.setPasswordHash(passwordHash);
        s.setStatus(StaffStatus.ACTIVE);
        s.setRoles(new HashSet<>(Set.of(role)));
        return s;
    }

    private VenueStaffAssignment assignment(StaffUser staff, UUID venueId) {
        Venue venue = new Venue();
        venue.setId(venueId);
        VenueStaffAssignment a = new VenueStaffAssignment();
        a.setStaffUser(staff);
        a.setVenue(venue);
        a.setActive(true);
        return a;
    }

    // --- per-account login lockout ---

    @Test
    void loginRefusedWithoutTouchingCredentialsWhileAccountIsLocked() {
        org.mockito.Mockito.doThrow(new com.beta.loyalty.exception.TooManyRequestsException("locked", 60))
                .when(loginAttemptService).assertNotLocked("locked@example.com");

        assertThatThrownBy(() -> authService.login(new LoginRequest("locked@example.com", "Password123!")))
                .isInstanceOf(com.beta.loyalty.exception.TooManyRequestsException.class);

        verify(staffRepo, never()).findByEmailIgnoreCase(any());
        verify(customerRepo, never()).findAllByEmailIgnoreCase(any());
        verify(loginAttemptService, never()).recordFailure(any());
    }

    @Test
    void wrongPasswordIsCountedAsFailedAttempt() {
        Customer customer = new Customer();
        customer.setId(UUID.randomUUID());
        customer.setStatus(CustomerStatus.ACTIVE);
        customer.setPasswordHash("hash");
        when(staffRepo.findByEmailIgnoreCase("c@example.com")).thenReturn(Optional.empty());
        when(customerRepo.findAllByEmailIgnoreCase("c@example.com")).thenReturn(java.util.List.of(customer));
        when(passwordEncoder.matches("wrong", "hash")).thenReturn(false);

        assertThatThrownBy(() -> authService.login(new LoginRequest("c@example.com", "wrong")))
                .isInstanceOf(UnauthorizedException.class);

        verify(loginAttemptService).recordFailure("c@example.com");
        verify(loginAttemptService, never()).reset(any());
    }

    @Test
    void unknownAccountIsCountedToo() {
        when(staffRepo.findByEmailIgnoreCase("ghost@example.com")).thenReturn(Optional.empty());
        when(customerRepo.findAllByEmailIgnoreCase("ghost@example.com")).thenReturn(java.util.List.of());

        assertThatThrownBy(() -> authService.login(new LoginRequest("ghost@example.com", "whatever")))
                .isInstanceOf(UnauthorizedException.class);

        verify(loginAttemptService).recordFailure("ghost@example.com");
    }

    @Test
    void successfulLoginResetsFailureCounter() {
        Customer customer = new Customer();
        customer.setId(UUID.randomUUID());
        customer.setStatus(CustomerStatus.ACTIVE);
        customer.setPasswordHash("hash");
        when(staffRepo.findByEmailIgnoreCase("ok@example.com")).thenReturn(Optional.empty());
        when(customerRepo.findAllByEmailIgnoreCase("ok@example.com")).thenReturn(java.util.List.of(customer));
        when(passwordEncoder.matches("right", "hash")).thenReturn(true);

        authService.login(new LoginRequest("ok@example.com", "right"));

        verify(loginAttemptService).reset("ok@example.com");
        verify(loginAttemptService, never()).recordFailure(any());
    }

    // --- customer password login switched off (prod default) ---

    @Test
    void passwordLoginDisabled_rejectsCustomerRegisterAndLogin_butNotStaff() {
        AuthService prodAuth = authServiceWith(new AuthProperties(false, null, null));
        when(staffRepo.findByEmailIgnoreCase("cust@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> prodAuth.register(new RegisterRequest("cust@example.com", "cust", "Password123!")))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> prodAuth.login(new LoginRequest("cust@example.com", "Password123!")))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> prodAuth.customerLogin(new LoginRequest("cust@example.com", "Password123!")))
                .isInstanceOf(ForbiddenException.class);
        verify(customerRepo, never()).findAllByEmailIgnoreCase(any());
        verify(customerRepo, never()).save(any());

        // Staff are unaffected: the unified login still resolves them.
        StaffUser staff = staffUser(tenant(), "owner@example.com", "hash", "OWNER");
        when(staffRepo.findByEmailIgnoreCase("owner@example.com")).thenReturn(Optional.of(staff));
        when(passwordEncoder.matches("pw", "hash")).thenReturn(true);

        TokenResponse resp = prodAuth.login(new LoginRequest("owner@example.com", "pw"));
        assertThat(resp.roles()).containsExactly("ROLE_OWNER");
    }

    // --- Apple login ---

    @Test
    void appleLogin_firstTime_createsCustomerWithNameFromRequestAndLinksIdentity() {
        when(appleIdTokenVerifierService.verify("apple-token", "raw-nonce"))
                .thenReturn(new VerifiedOidcUser("apple-sub", "x@privaterelay.appleid.com", null));
        when(customerIdentityRepository.findByProviderAndProviderSubject(OauthProvider.APPLE, "apple-sub"))
                .thenReturn(Optional.empty());
        when(customerRepo.save(any(Customer.class))).thenAnswer(inv -> {
            Customer c = inv.getArgument(0);
            c.setId(UUID.randomUUID());
            return c;
        });

        TokenResponse resp = authService.customerAppleLogin(new AppleLoginRequest("apple-token", "raw-nonce", " Ana Anic "));

        assertThat(resp.roles()).containsExactly("ROLE_CUSTOMER");
        ArgumentCaptor<Customer> customer = ArgumentCaptor.forClass(Customer.class);
        verify(customerRepo).save(customer.capture());
        assertThat(customer.getValue().getDisplayName()).isEqualTo("Ana Anic");
        assertThat(customer.getValue().getEmail()).isEqualTo("x@privaterelay.appleid.com");
        // "x" is too short for a username, so the fallback base is used.
        assertThat(customer.getValue().getUsername()).isEqualTo("user");
        ArgumentCaptor<CustomerIdentity> identity = ArgumentCaptor.forClass(CustomerIdentity.class);
        verify(customerIdentityRepository).save(identity.capture());
        assertThat(identity.getValue().getProvider()).isEqualTo(OauthProvider.APPLE);
        assertThat(identity.getValue().getProviderSubject()).isEqualTo("apple-sub");
    }

    @Test
    void appleLogin_existingIdentity_logsInSameCustomer_andWorksWithPasswordLoginDisabled() {
        AuthService prodAuth = authServiceWith(new AuthProperties(false, null, null));
        Customer existing = new Customer();
        existing.setId(UUID.randomUUID());
        existing.setStatus(CustomerStatus.ACTIVE);
        CustomerIdentity ident = new CustomerIdentity();
        ident.setCustomer(existing);
        when(appleIdTokenVerifierService.verify("apple-token", null))
                .thenReturn(new VerifiedOidcUser("apple-sub", null, null));
        when(customerIdentityRepository.findByProviderAndProviderSubject(OauthProvider.APPLE, "apple-sub"))
                .thenReturn(Optional.of(ident));

        TokenResponse resp = prodAuth.customerAppleLogin(new AppleLoginRequest("apple-token", null, null));

        assertThat(resp.userId()).isEqualTo(existing.getId());
        verify(customerRepo, never()).save(any());
    }

    @Test
    void googleLogin_firstTime_derivesUniqueUsernameFromEmail() {
        when(googleIdTokenVerifierService.verify("google-token"))
                .thenReturn(new VerifiedOidcUser("google-sub", "Petar.Nesic@gmail.com", "Petar Nesic"));
        when(customerIdentityRepository.findByProviderAndProviderSubject(OauthProvider.GOOGLE, "google-sub"))
                .thenReturn(Optional.empty());
        when(customerRepo.existsByUsernameIgnoreCase("petarnesic")).thenReturn(true);
        when(customerRepo.save(any(Customer.class))).thenAnswer(inv -> {
            Customer c = inv.getArgument(0);
            c.setId(UUID.randomUUID());
            return c;
        });

        authService.customerGoogleLogin(new GoogleLoginRequest("google-token"));

        ArgumentCaptor<Customer> customer = ArgumentCaptor.forClass(Customer.class);
        verify(customerRepo).save(customer.capture());
        assertThat(customer.getValue().getUsername()).matches("petarnesic_[0-9]+").hasSizeLessThanOrEqualTo(32);
        assertThat(customer.getValue().getDisplayName()).isEqualTo("Petar Nesic");
    }
}
