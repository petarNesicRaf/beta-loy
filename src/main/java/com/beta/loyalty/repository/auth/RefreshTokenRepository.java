package com.beta.loyalty.repository.auth;

import com.beta.loyalty.domain.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {
    Optional<RefreshToken> findByToken(UUID token);

    // Uses the token up atomically: 1 = this caller won, 0 = someone else used it first (or it
    // expired meanwhile). Two parallel refreshes with one token can't both get a new session.
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query("""
        update RefreshToken r set r.revoked = true
        where r.token = :token and r.revoked = false and r.expiresAt > :now
    """)
    int markUsed(@org.springframework.data.repository.query.Param("token") UUID token,
                 @org.springframework.data.repository.query.Param("now") java.time.OffsetDateTime now);
    void deleteAllByUserId(UUID userId);
}
