package com.beta.loyalty.security.jwt;

import com.beta.loyalty.security.AuthPrincipal;
import com.beta.loyalty.security.UserType;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;

public class JwtService {
    private final SecretKey key;
    private final String issuer;
    private final long accessTokenSeconds;

    public JwtService(JwtProperties props) {
        byte[] secretBytes = props.secret().getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < 32) {
            throw new IllegalStateException(
                    "JWT_SECRET must be at least 32 characters (256 bits). " +
                    "Current length: " + secretBytes.length + " bytes.");
        }
        this.key = Keys.hmacShaKeyFor(secretBytes);
        this.issuer = props.issuer();
        this.accessTokenSeconds = props.accessTokenSeconds();
    }

    public String mintAccessToken(AuthPrincipal principal, List<String> roles) {
        Instant now = Instant.now();
        Instant exp = now.plusSeconds(accessTokenSeconds);

        JwtBuilder builder = Jwts.builder()
                .setIssuer(issuer)
                .setSubject(principal.userId().toString())
                .setIssuedAt(Date.from(now))
                .setExpiration(Date.from(exp))
                .claim("typ", principal.userType().name())
                .claim("roles", roles);

        if (principal.userType() == UserType.STAFF && principal.tenantId() != null) {
            builder.claim("tenantId", principal.tenantId().toString());
        }
        if (principal.userType() == UserType.STAFF && principal.venueId() != null) {
            builder.claim("venueId", principal.venueId().toString());
        }

        return builder.signWith(key).compact();
    }

    public Claims parseAndValidate(String token) {
        return Jwts.parserBuilder()
                .setSigningKey(key)
                .requireIssuer(issuer)
                .build()
                .parseClaimsJws(token)
                .getBody();
    }

}
