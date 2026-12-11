package com.beta.loyalty.security.google;

import com.beta.loyalty.security.AuthProperties;
import com.beta.loyalty.security.VerifiedOidcUser;
import com.beta.loyalty.exception.UnauthorizedException;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.jackson2.JacksonFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class GoogleIdTokenVerifierService {
    private final GoogleIdTokenVerifier verifier;
    private final boolean configured;

    public GoogleIdTokenVerifierService(AuthProperties props) {
        var clientIds = props.google().clientIds();
        this.configured = !clientIds.isEmpty();
        if (!configured) {
            log.warn("Google login disabled: app.auth.google.client-ids is not configured");
        }
        this.verifier = new GoogleIdTokenVerifier.Builder(new NetHttpTransport(), JacksonFactory.getDefaultInstance())
                .setAudience(clientIds)
                .build();
    }

    public VerifiedOidcUser verify(String idTokenString) {
        if (!configured) throw new UnauthorizedException("Google login is not available");
        try {
            GoogleIdToken idToken = verifier.verify(idTokenString);
            if (idToken == null) {
                logRejection(idTokenString);
                throw new UnauthorizedException("Invalid Google token");
            }

            GoogleIdToken.Payload payload = idToken.getPayload();

            String subject = payload.getSubject();
            // Only a verified address is trusted: an unverified one could be anyone's, and we
            // store emails as unique (it would lock the real owner out of registering).
            String email = Boolean.TRUE.equals(payload.getEmailVerified()) ? payload.getEmail() : null;
            String name = (String) payload.get("name");

            return new VerifiedOidcUser(subject, email, name);
        } catch (UnauthorizedException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Google token rejected: {}", e.getMessage());
            throw new UnauthorizedException("Invalid Google token");
        }
    }

    // The verifier only says "no"; log the claims that usually explain why (wrong client ID, expired).
    private void logRejection(String idTokenString) {
        try {
            var payload = GoogleIdToken.parse(JacksonFactory.getDefaultInstance(), idTokenString).getPayload();
            log.warn("Google token rejected: aud={} (accepted: {}), iss={}, exp={}",
                    payload.getAudience(), verifier.getAudience(), payload.getIssuer(),
                    payload.getExpirationTimeSeconds() == null ? null
                            : java.time.Instant.ofEpochSecond(payload.getExpirationTimeSeconds()));
        } catch (Exception e) {
            log.warn("Google token rejected: not a parseable ID token");
        }
    }

}
