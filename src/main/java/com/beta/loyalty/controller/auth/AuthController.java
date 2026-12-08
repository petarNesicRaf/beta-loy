package com.beta.loyalty.controller.auth;

import com.beta.loyalty.dto.auth.AppleLoginRequest;
import com.beta.loyalty.dto.auth.AuthMeResponse;
import com.beta.loyalty.dto.auth.LoginRequest;
import com.beta.loyalty.dto.auth.RefreshRequest;
import com.beta.loyalty.dto.auth.RegisterRequest;
import com.beta.loyalty.dto.auth.TokenResponse;
import com.beta.loyalty.dto.auth.GoogleLoginRequest;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.security.AuthProperties;
import com.beta.loyalty.service.auth.AuthService;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AllArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/auth")
@AllArgsConstructor
@Tag(
        name = "Auth",
        description = "Classic email/password auth (customer self-signup, unified customer+staff login), Google/Apple login, and legacy split logins"
)
public class AuthController {

    // Fields Apple form-POSTs to the web-flow redirect URI; anything else is dropped.
    private static final List<String> APPLE_CALLBACK_PARAMS = List.of("code", "id_token", "state", "user", "error");

    private final AuthService authService;
    private final AuthProperties authProperties;

    // Open, unauthenticated customer self-signup. Can only ever produce ROLE_CUSTOMER -
    // see RegisterRequest and AuthService.register().
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public TokenResponse register(@Valid @RequestBody RegisterRequest req) {
        return authService.register(req);
    }

    // Unified login for BOTH customers and staff/owners. The caller never declares a role -
    // the backend resolves it from provisioning records (see AuthService.login()).
    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    // Client convenience only ("which UI shell do I render") - not a security boundary.
    @GetMapping("/me")
    public AuthMeResponse me() {
        return authService.me();
    }

    @PostMapping("/google")
    public TokenResponse google(@Valid @RequestBody GoogleLoginRequest req) {
        return authService.customerGoogleLogin(req);
    }

    // iOS (native) and Android (after the web flow below) both end up here with an identity token.
    @PostMapping("/apple")
    public TokenResponse apple(@Valid @RequestBody AppleLoginRequest req) {
        return authService.customerAppleLogin(req);
    }

    // Redirect URI of the Sign in with Apple *web* flow, which Android has to use (no native SDK).
    // Apple form-POSTs code/id_token/state/user here; we verify nothing - we just bounce the
    // parameters back into the Android app via an intent:// URL, and the app then calls POST /apple
    // with the id_token like iOS does. This is the pattern Android Sign in with Apple libraries
    // (e.g. Flutter's sign_in_with_apple) expect; 307 matches their reference server.
    @PostMapping(value = "/apple/callback", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Void> appleCallback(@RequestParam MultiValueMap<String, String> params) {
        var apple = authProperties.apple();
        if (apple.androidPackage() == null || apple.androidPackage().isBlank()) {
            throw new NotFoundException("Apple web callback is not configured");
        }
        String query = params.entrySet().stream()
                .filter(e -> APPLE_CALLBACK_PARAMS.contains(e.getKey()) && !e.getValue().isEmpty())
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue().get(0), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        String scheme = apple.androidCallbackScheme() == null || apple.androidCallbackScheme().isBlank()
                ? "signinwithapple" : apple.androidCallbackScheme();
        String target = "intent://callback?" + query
                + "#Intent;package=" + apple.androidPackage() + ";scheme=" + scheme + ";end";
        return ResponseEntity.status(HttpStatus.TEMPORARY_REDIRECT).header(HttpHeaders.LOCATION, target).build();
    }

    // --- Legacy split endpoints, kept for backward compatibility - prefer /login above. ---

    @PostMapping("/customer/login")
    public TokenResponse customerLogin(@Valid @RequestBody LoginRequest request) {
        return authService.customerLogin(request);
    }

    @PostMapping("/staff/login")
    public TokenResponse staffLogin(@Valid @RequestBody LoginRequest request) {
        return authService.staffLogin(request);
    }

    @PostMapping("/refresh")
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest req) {
        return authService.refresh(req.refreshToken());
    }

    // Authenticated (not in SecurityConfig's permitAll list): a person with a customer and a staff
    // role swaps the current token for the other one. availableRoles in every TokenResponse says
    // which roles there are.
    @PostMapping("/switch-role")
    public TokenResponse switchRole(@Valid @RequestBody com.beta.loyalty.dto.auth.SwitchRoleRequest req) {
        return authService.switchRole(req.role(), req.staffUserId());
    }

    @GetMapping("/staff-profiles")
    public java.util.List<com.beta.loyalty.dto.auth.StaffProfileResponse> staffProfiles() {
        return authService.staffProfiles();
    }
}
