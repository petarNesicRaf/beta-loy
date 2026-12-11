package com.beta.loyalty.security.apple;

import com.beta.loyalty.exception.UnauthorizedException;
import com.beta.loyalty.security.AuthProperties;
import com.beta.loyalty.security.VerifiedOidcUser;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SigningKeyResolverAdapter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Verifies Sign in with Apple identity tokens (RS256 JWTs signed with one of Apple's rotating
 * keys published at {@value #JWKS_URL}): signature, iss, aud (one of app.auth.apple.client-ids),
 * exp and, when present, the nonce.
 */
@Slf4j
@Service
public class AppleIdTokenVerifierService {

    static final String ISSUER = "https://appleid.apple.com";
    private static final String JWKS_URL = ISSUER + "/auth/keys";
    // Apple rotates keys rarely; refresh daily, and on an unknown kid at most once a minute
    // (so garbage tokens can't make us hammer Apple's endpoint).
    private static final Duration MAX_KEY_AGE = Duration.ofHours(24);
    private static final Duration MIN_REFRESH_INTERVAL = Duration.ofMinutes(1);

    private final Set<String> clientIds;
    private final Supplier<Map<String, PublicKey>> keyLoader;
    private final Clock clock;

    private volatile Map<String, PublicKey> keys = Map.of();
    private volatile Instant keysFetchedAt = Instant.EPOCH;
    // Last fetch attempt, successful or not: Apple being down must not cost every login a fetch.
    private volatile Instant lastAttemptAt = Instant.EPOCH;

    @Autowired
    public AppleIdTokenVerifierService(AuthProperties props, RestClient.Builder builder) {
        this(props, jwksLoader(builder.baseUrl(JWKS_URL).build()), Clock.systemUTC());
        if (clientIds.isEmpty()) {
            log.warn("Apple login disabled: app.auth.apple.client-ids is not configured");
        }
    }

    // Test seam: lets tests supply their own signing keys instead of Apple's JWKS endpoint.
    AppleIdTokenVerifierService(AuthProperties props, Supplier<Map<String, PublicKey>> keyLoader, Clock clock) {
        this.clientIds = Set.copyOf(props.apple().clientIds());
        this.keyLoader = keyLoader;
        this.clock = clock;
    }

    public VerifiedOidcUser verify(String identityToken, String rawNonce) {
        if (clientIds.isEmpty()) throw new UnauthorizedException("Apple login is not available");

        Claims claims;
        try {
            claims = Jwts.parserBuilder()
                    .setSigningKeyResolver(new SigningKeyResolverAdapter() {
                        @Override
                        public Key resolveSigningKey(JwsHeader header, Claims c) {
                            return keyFor(header.getKeyId());
                        }
                    })
                    .requireIssuer(ISSUER)
                    .setAllowedClockSkewSeconds(60)
                    .setClock(() -> Date.from(clock.instant()))
                    .build()
                    .parseClaimsJws(identityToken)
                    .getBody();
        } catch (JwtException | IllegalArgumentException e) {
            throw new UnauthorizedException("Invalid Apple token");
        }

        if (claims.getAudience() == null || !clientIds.contains(claims.getAudience())) {
            throw new UnauthorizedException("Invalid Apple token");
        }
        if (claims.getSubject() == null || claims.getSubject().isBlank()) {
            throw new UnauthorizedException("Invalid Apple token");
        }
        verifyNonce(claims.get("nonce", String.class), rawNonce);

        // email is only trusted when Apple says it is verified (relay addresses always are).
        String email = isTrue(claims.get("email_verified")) ? claims.get("email", String.class) : null;
        return new VerifiedOidcUser(claims.getSubject(), email, null);
    }

    private static void verifyNonce(String tokenNonce, String rawNonce) {
        boolean clientSentNonce = rawNonce != null && !rawNonce.isBlank();
        if (tokenNonce == null && !clientSentNonce) return;
        if (tokenNonce == null || !clientSentNonce || !MessageDigest.isEqual(
                tokenNonce.getBytes(StandardCharsets.UTF_8),
                sha256Hex(rawNonce).getBytes(StandardCharsets.UTF_8))) {
            throw new UnauthorizedException("Invalid Apple token");
        }
    }

    // Apple sends booleans in this token as either JSON booleans or "true"/"false" strings.
    private static boolean isTrue(Object claim) {
        return claim instanceof Boolean b ? b : "true".equals(claim);
    }

    private Key keyFor(String kid) {
        if (kid == null) throw new UnauthorizedException("Invalid Apple token");
        Instant now = clock.instant();
        PublicKey key = keys.get(kid);
        boolean stale = keysFetchedAt.plus(MAX_KEY_AGE).isBefore(now);
        if (key == null || stale) {
            refreshKeys(now, stale);
            key = keys.get(kid);
        }
        if (key == null) throw new UnauthorizedException("Invalid Apple token");
        return key;
    }

    private synchronized void refreshKeys(Instant now, boolean stale) {
        if (lastAttemptAt.plus(MIN_REFRESH_INTERVAL).isAfter(now)) return;
        lastAttemptAt = now;
        try {
            keys = Map.copyOf(keyLoader.get());
            keysFetchedAt = now;
        } catch (Exception e) {
            // Keep serving with the keys we have; a token signed with a key we lack just fails.
            log.warn("Fetching Apple signing keys failed: {}", e.getMessage());
        }
    }

    private static Supplier<Map<String, PublicKey>> jwksLoader(RestClient restClient) {
        return () -> {
            Jwks jwks = restClient.get().retrieve().body(Jwks.class);
            if (jwks == null || jwks.keys() == null) throw new IllegalStateException("empty JWKS response");
            return jwks.keys().stream()
                    .filter(k -> "RSA".equals(k.kty()) && k.kid() != null)
                    .collect(Collectors.toMap(Jwk::kid, Jwk::toPublicKey));
        };
    }

    private static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // Minimal shape of Apple's JWKS response - only the fields we need.
    private record Jwks(List<Jwk> keys) {}

    private record Jwk(String kty, String kid, String n, String e) {
        PublicKey toPublicKey() {
            try {
                var decoder = Base64.getUrlDecoder();
                var spec = new RSAPublicKeySpec(new BigInteger(1, decoder.decode(n)), new BigInteger(1, decoder.decode(e)));
                return KeyFactory.getInstance("RSA").generatePublic(spec);
            } catch (Exception ex) {
                throw new IllegalStateException("Invalid Apple JWK " + kid, ex);
            }
        }
    }
}
