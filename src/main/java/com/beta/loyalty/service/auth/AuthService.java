package com.beta.loyalty.service.auth;

import com.beta.loyalty.exception.ConflictException;
import com.beta.loyalty.exception.ForbiddenException;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.security.AuthPrincipal;
import com.beta.loyalty.security.CurrentUser;
import com.beta.loyalty.security.UserType;
import com.beta.loyalty.dto.auth.AuthMeResponse;
import com.beta.loyalty.dto.auth.LoginRequest;
import com.beta.loyalty.dto.auth.RegisterRequest;
import com.beta.loyalty.dto.auth.TokenResponse;
import com.beta.loyalty.security.jwt.JwtService;
import com.beta.loyalty.repository.auth.CustomerAuthRepository;
import com.beta.loyalty.repository.auth.StaffAuthRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import com.beta.loyalty.security.OauthProvider;
import com.beta.loyalty.security.AuthProperties;
import com.beta.loyalty.security.VerifiedOidcUser;
import com.beta.loyalty.security.apple.AppleIdTokenVerifierService;
import com.beta.loyalty.security.google.GoogleIdTokenVerifierService;
import com.beta.loyalty.dto.auth.AppleLoginRequest;
import com.beta.loyalty.dto.auth.GoogleLoginRequest;
import com.beta.loyalty.repository.auth.CustomerIdentityRepository;
import com.beta.loyalty.exception.UnauthorizedException;
import com.beta.loyalty.security.jwt.JwtProperties;
import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.CustomerIdentity;
import com.beta.loyalty.domain.enums.CustomerStatus;
import com.beta.loyalty.domain.enums.StaffStatus;
import com.beta.loyalty.domain.StaffUser;
import com.beta.loyalty.domain.RefreshToken;
import lombok.AllArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.stream.Collectors;


@AllArgsConstructor
@Service
public class AuthService {
    private final CustomerAuthRepository customerRepo;
    private final StaffAuthRepository staffRepo;
    private final VenueStaffAssignmentRepository venueStaffAssignmentRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final JwtProperties jwtProps;
    private final CustomerIdentityRepository customerIdentityRepository;
    private final GoogleIdTokenVerifierService googleIdTokenVerifierService;
    private final RefreshTokenService refreshTokenService;
    private final LoginAttemptService loginAttemptService;
    private final AppleIdTokenVerifierService appleIdTokenVerifierService;
    private final AuthProperties authProperties;

    // --- Customer self-signup ---

    // Open, unauthenticated. There is no role/tenant/venue input anywhere on RegisterRequest,
    // so this can only ever produce a ROLE_CUSTOMER account - staff are provisioned exclusively
    // by an owner via POST /api/venue/staff (VenueStaffService).
    @Transactional
    public TokenResponse register(RegisterRequest req) {
        assertCustomerPasswordLoginEnabled();
        if (customerRepo.existsByEmailIgnoreCase(req.email())) {
            throw new ConflictException("Email already in use");
        }
        if (customerRepo.existsByUsernameIgnoreCase(req.username())) {
            throw new ConflictException("Username already in use");
        }

        Customer customer = new Customer();
        customer.setEmail(req.email());
        customer.setUsername(req.username());
        customer.setPasswordHash(passwordEncoder.encode(req.password()));
        customer.setStatus(CustomerStatus.ACTIVE);
        customer = customerRepo.save(customer);

        return issueCustomerToken(customer);
    }

    // --- Unified classic login: same endpoint for customers AND staff/owners.
    // The caller never declares a role - we resolve it from provisioning records. A staff
    // account shadows a customer account sharing the same email (an owner-provisioned work
    // login always takes priority over a coincidentally-matching personal signup).

    public TokenResponse login(LoginRequest req) {
        return withLockout(req.identifier(), () -> doLogin(req));
    }

    private TokenResponse doLogin(LoginRequest req) {
        if (looksLikeEmail(req.identifier())) {
            Optional<StaffUser> staffMatch = staffRepo.findByEmailIgnoreCase(req.identifier());
            if (staffMatch.isPresent()) {
                StaffUser staff = staffMatch.get();
                // Password first: without it, nobody learns whether the account is disabled.
                if (!passwordEncoder.matches(req.password(), staff.getPasswordHash())) {
                    throw new UnauthorizedException("Invalid credentials");
                }
                if (staff.getStatus() == StaffStatus.DISABLED) {
                    throw new UnauthorizedException("Staff user is disabled");
                }
                return issueStaffToken(staff);
            }
        }

        assertCustomerPasswordLoginEnabled();
        Customer customer = findCustomerByIdentifier(req.identifier());
        if (!passwordEncoder.matches(req.password(), customer.getPasswordHash())) {
            throw new UnauthorizedException("Invalid credentials");
        }
        if (customer.getStatus() == CustomerStatus.DISABLED) {
            throw new UnauthorizedException("Customer is disabled");
        }
        return issueCustomerToken(customer);
    }

    // Customers sign in with Google/Apple only where app.auth.customer-password-login-enabled is
    // off (prod by default). Checked before any lookup, so it never hints at which accounts exist.
    private void assertCustomerPasswordLoginEnabled() {
        if (!authProperties.customerPasswordLoginEnabled()) {
            throw new ForbiddenException("Password login is disabled for customers");
        }
    }

    // Per-account brute-force lockout around every password login (see LoginAttemptService):
    // refuse outright while locked, count each rejected attempt - unknown identifiers and
    // disabled accounts included, so the response never hints at which accounts exist - and
    // clear the counter on success. Only auth rejections count; anything else (e.g. a
    // provisioning conflict after a correct password) is not a guess.
    private TokenResponse withLockout(String identifier, Supplier<TokenResponse> login) {
        loginAttemptService.assertNotLocked(identifier);
        TokenResponse response;
        try {
            response = login.get();
        } catch (UnauthorizedException | NotFoundException e) {
            loginAttemptService.recordFailure(identifier);
            throw e;
        }
        loginAttemptService.reset(identifier);
        return response;
    }

    // --- "Who am I" - client convenience only, not a security boundary (see AuthMeResponse). ---

    @Transactional(readOnly = true)
    public AuthMeResponse me() {
        AuthPrincipal p = CurrentUser.requirePrincipal();

        if (p.userType() == UserType.CUSTOMER) {
            Customer c = customerRepo.findById(p.userId())
                    .orElseThrow(() -> new NotFoundException("Customer not found"));
            return new AuthMeResponse(c.getId(), "CUSTOMER", null, null, c.getEmail(), c.getDisplayName());
        }

        StaffUser staff = staffRepo.findById(p.userId())
                .orElseThrow(() -> new NotFoundException("Staff not found"));
        String role = CurrentUser.isPlatformAdmin() ? "PLATFORM_ADMIN"
                : CurrentUser.hasRole("OWNER") ? "OWNER" : "STAFF";
        // Staff who joined with Google/Apple have no email/name of their own: the linked account's.
        return new AuthMeResponse(staff.getId(), role, p.tenantId(), p.venueId(), staff.emailToShow(), staff.nameToShow());
    }

    // --- Social login (customers only): the provider proves identity, we issue our own JWT ---

    @Transactional
    public TokenResponse customerGoogleLogin(GoogleLoginRequest req) {
        var oidc = googleIdTokenVerifierService.verify(req.idToken());
        return customerSocialLogin(OauthProvider.GOOGLE, oidc, oidc.fullName());
    }

    @Transactional
    public TokenResponse customerAppleLogin(AppleLoginRequest req) {
        var oidc = appleIdTokenVerifierService.verify(req.idToken(), req.nonce());
        // Apple never puts the name in the token - only the client sees it, on first sign-in.
        return customerSocialLogin(OauthProvider.APPLE, oidc, req.fullName());
    }

    // Logs in the customer linked to (provider, sub), or signs one up on first use. Deliberately
    // no linking by email: Apple often hands out relay addresses, and a matching email from one
    // provider is not proof of owning a password account.
    private TokenResponse customerSocialLogin(OauthProvider provider, VerifiedOidcUser oidc, String fullName) {
        var existing = customerIdentityRepository.findByProviderAndProviderSubject(provider, oidc.subject());
        Customer customer;
        if (existing.isPresent()) {
            customer = existing.get().getCustomer();
        } else {
            customer = new Customer();
            customer.setStatus(CustomerStatus.ACTIVE);
            customer.setUsername(generateUsername(oidc.email(), fullName));
            // Keep customer emails unique: if a (password) account already has this email, the new
            // social account doesn't copy it (it stays on the CustomerIdentity). No linking either.
            if (oidc.email() != null && !oidc.email().isBlank() && !customerRepo.existsByEmailIgnoreCase(oidc.email())) {
                customer.setEmail(oidc.email());
            }
            if (fullName != null && !fullName.isBlank()) {
                customer.setDisplayName(fullName.trim());
            }
            customer = customerRepo.save(customer);

            var ident = new CustomerIdentity();
            ident.setCustomer(customer);
            ident.setProvider(provider);
            ident.setProviderSubject(oidc.subject());
            ident.setEmail(oidc.email());
            customerIdentityRepository.save(ident);
        }

        if (customer.getStatus() == CustomerStatus.DISABLED) {
            throw new UnauthorizedException("Customer is disabled");
        }

        return issueCustomerToken(customer);
    }

    // Social signups have no chosen username, but it is mandatory and unique - derive one from the
    // email's local part (or the name), in the same shape /register enforces (3-32 chars of
    // [a-z0-9_]), adding a random suffix until it is free. The customer can rename it later.
    private String generateUsername(String email, String fullName) {
        String source = email != null && email.contains("@") ? email.substring(0, email.indexOf('@')) : fullName;
        String base = source == null ? "" : source.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "");
        if (base.length() < 3) base = "user";
        if (base.length() > 24) base = base.substring(0, 24);
        if (!customerRepo.existsByUsernameIgnoreCase(base)) return base;
        var random = ThreadLocalRandom.current();
        while (true) {
            String candidate = base + "_" + random.nextInt(1000, 10_000_000);
            if (!customerRepo.existsByUsernameIgnoreCase(candidate)) return candidate;
        }
    }

    // --- Existing split endpoints (kept for backward compatibility) ---

    public TokenResponse customerLogin(LoginRequest req) {
        return withLockout(req.identifier(), () -> doCustomerLogin(req));
    }

    private TokenResponse doCustomerLogin(LoginRequest req) {
        assertCustomerPasswordLoginEnabled();
        Customer customer = findCustomerByIdentifier(req.identifier());
        if (!passwordEncoder.matches(req.password(), customer.getPasswordHash())) {
            throw new UnauthorizedException("Invalid credentials");
        }
        if (customer.getStatus() == CustomerStatus.DISABLED) {
            throw new UnauthorizedException("Customer is disabled");
        }
        return issueCustomerToken(customer);
    }

    public TokenResponse staffLogin(LoginRequest req) {
        return withLockout(req.identifier(), () -> doStaffLogin(req));
    }

    private TokenResponse doStaffLogin(LoginRequest req) {
        StaffUser staff = findStaffByIdentifier(req.identifier());
        if (!passwordEncoder.matches(req.password(), staff.getPasswordHash())) {
            throw new UnauthorizedException("Invalid credentials");
        }
        if (staff.getStatus() == StaffStatus.DISABLED) {
            throw new UnauthorizedException("Staff user is disabled");
        }
        return issueStaffToken(staff);
    }

    // --- Refresh: re-check the account, never trust the old token's claims ---

    /**
     * Swaps a refresh token for a new pair. The account is read again from the database, so a
     * disabled or deleted account can no longer refresh (its sessions are ended), and role / venue
     * changes made by the owner take effect on the next refresh instead of being copied forward
     * from the token issued at login.
     * A 401/409 here must still commit: the presented token stays spent and revocations stick.
     */
    @Transactional(noRollbackFor = {UnauthorizedException.class, ConflictException.class})
    public TokenResponse refresh(String rawRefreshToken) {
        RefreshToken rt = refreshTokenService.consume(rawRefreshToken);
        UUID userId = rt.getUserId();

        if (rt.getUserType() == UserType.CUSTOMER) {
            Customer customer = customerRepo.findById(userId).orElse(null);
            if (customer == null || customer.getStatus() == CustomerStatus.DISABLED) {
                refreshTokenService.revokeAll(userId);
                throw new UnauthorizedException("Account is disabled");
            }
            return issueCustomerToken(customer);
        }

        StaffUser staff = staffRepo.findById(userId).orElse(null);
        // A profile that came from a join request lives only as long as the person's own account:
        // once that is deleted/disabled, its staff sessions end too.
        boolean personGone = staff != null && staff.getCustomer() != null && linkedActiveCustomer(staff) == null;
        if (staff == null || staff.getStatus() == StaffStatus.DISABLED || personGone) {
            refreshTokenService.revokeAll(userId);
            throw new UnauthorizedException("Account is disabled");
        }
        return issueStaffToken(staff); // roles and venue recomputed now
    }

    // --- Switching between the customer and staff role of one person ---

    /**
     * A person who signs in with Google/Apple has a customer account and, once an owner approved
     * their join request, one or more staff profiles linked to it. This swaps the current token for
     * one of the other role, after checking in the database that the link and the profile are still
     * valid (a disabled staff profile can't be switched to). staffUserId picks the profile when the
     * person works for more than one business; see staffProfiles().
     */
    @Transactional
    public TokenResponse switchRole(String role, UUID staffUserId) {
        Customer person = currentPerson();
        if ("CUSTOMER".equalsIgnoreCase(role)) {
            return issueCustomerToken(person);
        }
        if (!"STAFF".equalsIgnoreCase(role)) {
            throw new IllegalArgumentException("role must be CUSTOMER or STAFF");
        }

        List<StaffUser> profiles = usableStaffProfiles(person.getId());
        if (profiles.isEmpty()) {
            throw new ForbiddenException("Nemate odobren pristup nijednom lokalu.");
        }
        StaffUser staff;
        if (staffUserId != null) {
            staff = profiles.stream().filter(s -> s.getId().equals(staffUserId)).findFirst()
                    .orElseThrow(() -> new ForbiddenException("Nemate pristup ovom lokalu."));
        } else if (profiles.size() == 1) {
            staff = profiles.get(0);
        } else {
            throw new ConflictException("Radite u više firmi - izaberite lokal (staffUserId).");
        }
        return issueStaffToken(staff);
    }

    /** The staff profiles the current person can switch to (for the "choose a venue" screen). */
    @Transactional(readOnly = true)
    public List<com.beta.loyalty.dto.auth.StaffProfileResponse> staffProfiles() {
        Customer person = currentPerson();
        return usableStaffProfiles(person.getId()).stream()
                .map(s -> {
                    var a = venueStaffAssignmentRepository.findAllByStaffUserIdAndActiveTrue(s.getId());
                    var venue = a.isEmpty() ? null : a.get(0).getVenue();
                    return new com.beta.loyalty.dto.auth.StaffProfileResponse(
                            s.getId(), s.getTenant().getId(),
                            venue == null ? null : venue.getId(),
                            venue == null ? null : venue.getName(),
                            hasRole(s, "OWNER") ? "OWNER" : "STAFF");
                })
                .toList();
    }

    // The customer account behind the current token: the token's own user for a customer token,
    // the linked account for a staff token. Password-only staff accounts have none.
    private Customer currentPerson() {
        AuthPrincipal p = CurrentUser.requirePrincipal();
        UUID personId;
        if (p.userType() == UserType.CUSTOMER) {
            personId = p.userId();
        } else {
            personId = staffRepo.findById(p.userId())
                    .map(StaffUser::getCustomer)
                    .map(Customer::getId)
                    .orElseThrow(() -> new ForbiddenException(
                            "Ovaj nalog nije povezan sa Google/Apple nalogom."));
        }
        Customer person = customerRepo.findById(personId)
                .orElseThrow(() -> new UnauthorizedException("Account not found"));
        if (person.getStatus() == CustomerStatus.DISABLED) {
            throw new UnauthorizedException("Account is disabled");
        }
        return person;
    }

    // Active staff profiles of this person that issueStaffToken accepts: owners, or staff with
    // exactly one active venue (resolveVenueId refuses zero or several).
    private List<StaffUser> usableStaffProfiles(UUID customerId) {
        return staffRepo.findAllByCustomer_Id(customerId).stream()
                .filter(s -> s.getStatus() == StaffStatus.ACTIVE)
                .filter(s -> hasRole(s, "OWNER")
                        || venueStaffAssignmentRepository.findAllByStaffUserIdAndActiveTrue(s.getId()).size() == 1)
                .toList();
    }

    private static Customer linkedActiveCustomer(StaffUser staff) {
        Customer c = staff.getCustomer();
        return c != null && c.getStatus() != CustomerStatus.DISABLED ? c : null;
    }

    // --- Role-resolution + JWT issuance, decoupled from credential verification ---
    // Callers above prove identity (password check / Google ID token verify / freshly
    // registered); these two methods take an already-trusted Customer/StaffUser and turn it
    // into a token. A future social-login path (Google/Apple for staff, or additional
    // customer providers) plugs in by reusing these unchanged - it only needs to hand over a
    // verified Customer/StaffUser.

    private TokenResponse issueCustomerToken(Customer customer) {
        var principal = new AuthPrincipal(customer.getId(), UserType.CUSTOMER, null, null);
        var roles = List.of("ROLE_CUSTOMER");
        String token = jwtService.mintAccessToken(principal, roles);
        var rt = refreshTokenService.create(customer.getId(), UserType.CUSTOMER, null, null, roles);

        return new TokenResponse(
                token,
                "Bearer",
                jwtProps.accessTokenSeconds(),
                customer.getId(),
                UserType.CUSTOMER.name(),
                null,
                null,
                roles,
                rt.getToken().toString(),
                jwtProps.refreshTokenSeconds(),
                usableStaffProfiles(customer.getId()).isEmpty() ? List.of("CUSTOMER") : List.of("CUSTOMER", "STAFF")
        );
    }

    private TokenResponse issueStaffToken(StaffUser staff) {
        // Tenant roles are strictly binary: OWNER or STAFF (see VenueStaffService.ASSIGNABLE_ROLES) -
        // authorization only ever cares whether this account has an OWNER role - RoleHierarchy
        // (ROLE_OWNER > ROLE_STAFF) takes care of the rest. The seeded platform admin
        // (PlatformAdminSeeder) is the one exception: it works across tenants, so it has no venue.
        boolean isPlatformAdmin = hasRole(staff, "PLATFORM_ADMIN");
        boolean isOwner = hasRole(staff, "OWNER");
        List<String> roles = List.of(isPlatformAdmin ? "ROLE_PLATFORM_ADMIN" : isOwner ? "ROLE_OWNER" : "ROLE_STAFF");
        UUID venueId = isPlatformAdmin ? null : resolveVenueId(staff, isOwner);

        var principal = new AuthPrincipal(staff.getId(), UserType.STAFF, staff.getTenant().getId(), venueId);
        String token = jwtService.mintAccessToken(principal, roles);
        var rt = refreshTokenService.create(staff.getId(), UserType.STAFF, staff.getTenant().getId(), venueId, roles);

        return new TokenResponse(
                token,
                "Bearer",
                jwtProps.accessTokenSeconds(),
                staff.getId(),
                UserType.STAFF.name(),
                staff.getTenant().getId(),
                venueId,
                roles,
                rt.getToken().toString(),
                jwtProps.refreshTokenSeconds(),
                linkedActiveCustomer(staff) == null ? List.of("STAFF") : List.of("STAFF", "CUSTOMER")
        );
    }

    // Owners act tenant-wide (VenueController/RewardsController/etc. all scope by tenantId,
    // not venueId), so they get no venue claim. A rank-and-file staff member is provisioned
    // against exactly one venue (VenueStaffService.createStaff) - if that invariant has since
    // been violated (owner manually assigned them to a second venue) or never held (an
    // assignment was deactivated with nothing to replace it), login fails loudly instead of
    // silently guessing which venue to scope them to.
    private UUID resolveVenueId(StaffUser staff, boolean isOwner) {
        if (isOwner) return null;

        Set<UUID> venueIds = venueStaffAssignmentRepository.findAllByStaffUserIdAndActiveTrue(staff.getId())
                .stream()
                .map(a -> a.getVenue().getId())
                .collect(Collectors.toSet());

        if (venueIds.isEmpty()) {
            throw new ConflictException("Staff account has no active venue assignment - contact your venue owner");
        }
        if (venueIds.size() > 1) {
            throw new ConflictException("Staff account is assigned to multiple venues - contact your venue owner");
        }
        return venueIds.iterator().next();
    }

    private static boolean hasRole(StaffUser staff, String roleName) {
        return staff.getRoles().stream().anyMatch(r -> roleName.equalsIgnoreCase(r.getName()));
    }

    private Customer findCustomerByIdentifier(String identifier) {
        if (identifier == null || identifier.isBlank()) throw new UnauthorizedException("Invalid credentials");

        if (!identifier.contains("@")) {
            return customerRepo.findByPhone(identifier).orElseThrow(() -> new UnauthorizedException("Invalid credentials"));
        }
        // Customer email is not unique (older Google/Apple sign-ups copied an email a password
        // account already had): password login wants the account that has a password.
        List<Customer> matches = customerRepo.findAllByEmailIgnoreCase(identifier);
        return matches.stream().filter(c -> c.getPasswordHash() != null).findFirst()
                .or(() -> matches.stream().findFirst())
                .orElseThrow(() -> new UnauthorizedException("Invalid credentials"));
    }

    private StaffUser findStaffByIdentifier(String identifier) {
        if (identifier == null || identifier.isBlank() || !identifier.contains("@")) throw new UnauthorizedException("Invalid credentials");

        // Same answer as a wrong password: the response must not reveal which staff emails exist.
        return staffRepo.findByEmailIgnoreCase(identifier).orElseThrow(() -> new UnauthorizedException("Invalid credentials"));
    }

    private boolean looksLikeEmail(String identifier) {
        return identifier != null && identifier.contains("@");
    }

}
