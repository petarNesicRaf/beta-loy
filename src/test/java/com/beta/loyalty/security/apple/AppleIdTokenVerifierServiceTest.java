package com.beta.loyalty.security.apple;

import com.beta.loyalty.exception.UnauthorizedException;
import com.beta.loyalty.security.AuthProperties;
import com.beta.loyalty.security.VerifiedOidcUser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Signs tokens with a locally generated RSA key standing in for Apple's JWKS, so every check
 * (signature, kid lookup, iss, aud, exp, nonce, email_verified) runs without network access.
 */
class AppleIdTokenVerifierServiceTest {

    private static final String BUNDLE_ID = "com.beta.loyalty";
    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

    private KeyPair appleKey;
    private AtomicInteger jwksFetches;
    private AppleIdTokenVerifierService verifier;

    @BeforeEach
    void setUp() throws Exception {
        appleKey = rsaKeyPair();
        jwksFetches = new AtomicInteger();
        verifier = verifierWith(List.of(BUNDLE_ID), Map.of("kid-1", appleKey.getPublic()));
    }

    private AppleIdTokenVerifierService verifierWith(List<String> clientIds, Map<String, PublicKey> jwks) {
        var props = new AuthProperties(true, null, new AuthProperties.Apple(clientIds, null, null));
        return new AppleIdTokenVerifierService(props, () -> {
            jwksFetches.incrementAndGet();
            return jwks;
        }, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static KeyPair rsaKeyPair() throws Exception {
        var gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        return gen.generateKeyPair();
    }

    private io.jsonwebtoken.JwtBuilder token() {
        return Jwts.builder()
                .setHeaderParam("kid", "kid-1")
                .setIssuer("https://appleid.apple.com")
                .setAudience(BUNDLE_ID)
                .setSubject("001234.abcd")
                .setIssuedAt(Date.from(NOW.minusSeconds(10)))
                .setExpiration(Date.from(NOW.plusSeconds(600)))
                .claim("email", "x@privaterelay.appleid.com")
                .claim("email_verified", "true")
                .signWith(appleKey.getPrivate(), SignatureAlgorithm.RS256);
    }

    private static String sha256Hex(String s) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void validToken_returnsSubjectAndVerifiedEmail() {
        VerifiedOidcUser user = verifier.verify(token().compact(), null);

        assertThat(user.subject()).isEqualTo("001234.abcd");
        assertThat(user.email()).isEqualTo("x@privaterelay.appleid.com");
    }

    @Test
    void unverifiedEmail_isDropped() {
        VerifiedOidcUser user = verifier.verify(token().claim("email_verified", false).compact(), null);

        assertThat(user.email()).isNull();
    }

    @Test
    void nonce_mustMatchSha256OfRawNonce() throws Exception {
        String tokenWithNonce = token().claim("nonce", sha256Hex("raw-nonce")).compact();

        assertThat(verifier.verify(tokenWithNonce, "raw-nonce").subject()).isEqualTo("001234.abcd");
        assertThatThrownBy(() -> verifier.verify(tokenWithNonce, "other-nonce")).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> verifier.verify(tokenWithNonce, null)).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> verifier.verify(token().compact(), "raw-nonce")).isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void wrongAudience_isRejected() {
        assertThatThrownBy(() -> verifier.verify(token().setAudience("com.someone.else").compact(), null))
                .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void wrongIssuer_isRejected() {
        assertThatThrownBy(() -> verifier.verify(token().setIssuer("https://evil.example").compact(), null))
                .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void expiredToken_isRejected() {
        String expired = token().setExpiration(Date.from(NOW.minusSeconds(120))).compact();

        assertThatThrownBy(() -> verifier.verify(expired, null)).isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void tokenSignedWithForeignKey_isRejected() throws Exception {
        String forged = token().signWith(rsaKeyPair().getPrivate(), SignatureAlgorithm.RS256).compact();

        assertThatThrownBy(() -> verifier.verify(forged, null)).isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void unknownKid_refetchesJwksAtMostOncePerMinute() {
        String unknownKid = token().setHeaderParam("kid", "kid-unknown").compact();

        verifier.verify(token().compact(), null);
        assertThatThrownBy(() -> verifier.verify(unknownKid, null)).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> verifier.verify(unknownKid, null)).isInstanceOf(UnauthorizedException.class);

        assertThat(jwksFetches.get()).isEqualTo(1);
    }

    @Test
    void notConfigured_rejectsEverything() {
        var unconfigured = verifierWith(List.of(), Map.of("kid-1", appleKey.getPublic()));

        assertThatThrownBy(() -> unconfigured.verify(token().compact(), null))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("not available");
    }
}
