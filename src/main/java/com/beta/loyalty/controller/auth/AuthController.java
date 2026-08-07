package com.beta.loyalty.controller.auth;

import com.beta.loyalty.dto.auth.AuthMeResponse;
import com.beta.loyalty.dto.auth.LoginRequest;
import com.beta.loyalty.dto.auth.RefreshRequest;
import com.beta.loyalty.dto.auth.RegisterRequest;
import com.beta.loyalty.dto.auth.TokenResponse;
import com.beta.loyalty.dto.auth.GoogleLoginRequest;
import com.beta.loyalty.service.auth.AuthService;
import com.beta.loyalty.service.auth.RefreshTokenService;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AllArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;
@RestController
@RequestMapping("/api/v1/auth")
@AllArgsConstructor
@Tag(
        name = "Auth",
        description = "Classic email/password auth (customer self-signup, unified customer+staff login), Google login, and legacy split logins"
)
public class AuthController {

    private final AuthService authService;
    private final RefreshTokenService refreshTokenService;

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
        return refreshTokenService.rotate(req.refreshToken());
    }
}
