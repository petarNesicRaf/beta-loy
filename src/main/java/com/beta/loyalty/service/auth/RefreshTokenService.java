package com.beta.loyalty.service.auth;

import com.beta.loyalty.domain.RefreshToken;
import com.beta.loyalty.exception.UnauthorizedException;
import com.beta.loyalty.repository.auth.RefreshTokenRepository;
import com.beta.loyalty.security.UserType;
import com.beta.loyalty.security.jwt.JwtProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RefreshTokenService {

    private final RefreshTokenRepository refreshTokenRepository;
    private final JwtProperties jwtProps;

    @Transactional
    public RefreshToken create(UUID userId, UserType userType, UUID tenantId, UUID venueId, List<String> roles) {
        RefreshToken rt = new RefreshToken();
        rt.setToken(UUID.randomUUID());
        rt.setUserId(userId);
        rt.setUserType(userType);
        rt.setTenantId(tenantId);
        rt.setVenueId(venueId);
        rt.setRoles(String.join(",", roles));
        rt.setExpiresAt(OffsetDateTime.now().plusSeconds(jwtProps.refreshTokenSeconds()));
        rt.setRevoked(false);
        return refreshTokenRepository.save(rt);
    }

    /**
     * Checks a refresh token and uses it up (single use: rotation prevents replay). Returns the
     * spent token so the caller can issue a fresh pair - AuthService.refresh, which re-reads the
     * account from the database instead of trusting what this token recorded at login.
     * Runs in its own transaction so the token stays spent even if issuing the new pair fails.
     */
    @Transactional
    public RefreshToken consume(String rawToken) {
        UUID tokenUuid;
        try {
            tokenUuid = UUID.fromString(rawToken);
        } catch (IllegalArgumentException e) {
            throw new UnauthorizedException("Invalid refresh token");
        }

        RefreshToken rt = refreshTokenRepository.findByToken(tokenUuid)
                .orElseThrow(() -> new UnauthorizedException("Refresh token not found"));

        if (rt.isRevoked()) {
            throw new UnauthorizedException("Refresh token has been revoked");
        }
        if (rt.getExpiresAt().isBefore(OffsetDateTime.now())) {
            throw new UnauthorizedException("Refresh token has expired");
        }

        rt.setRevoked(true);
        return refreshTokenRepository.save(rt);
    }

    /**
     * Ends every session of this user: all their refresh tokens are deleted, so the next refresh
     * fails with 401 and the app has to log in again. Their current access token still works until
     * it expires (at most jwt access-token lifetime, 1 h).
     */
    @Transactional
    public void revokeAll(UUID userId) {
        refreshTokenRepository.deleteAllByUserId(userId);
    }
}
