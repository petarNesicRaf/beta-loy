package com.beta.loyalty.service.staff;

import com.beta.loyalty.domain.Venue;
import com.beta.loyalty.dto.venue.VenueJoinCodeResponse;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.repository.venue.VenueRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.Locale;
import java.util.UUID;

/**
 * The venue's join code, e.g. "DORCOL-7KQ4ZP": a readable prefix from the venue name plus 6 random
 * characters without look-alikes (no 0/O, 1/I/L). The code only lets someone ASK to join; the
 * owner still approves each request, so it can be said out loud or pinned in the kitchen. If it
 * leaks and unwanted requests pile up, the owner makes a new one.
 */
@Service
@RequiredArgsConstructor
public class VenueJoinCodeService {

    private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final int RANDOM_LENGTH = 6;
    private static final int MAX_PREFIX = 8;

    private final VenueRepository venueRepository;
    private final SecureRandom random = new SecureRandom();

    /** Shows the code, creating it the first time. */
    @Transactional
    public VenueJoinCodeResponse get(UUID tenantId, UUID venueId) {
        Venue venue = findForTenant(tenantId, venueId);
        if (venue.getJoinCode() == null) {
            venue.setJoinCode(newUniqueCode(venue.getName()));
        }
        return toResponse(venue);
    }

    /** A new code; the old one stops working. Pending requests made with it stay. */
    @Transactional
    public VenueJoinCodeResponse regenerate(UUID tenantId, UUID venueId) {
        Venue venue = findForTenant(tenantId, venueId);
        venue.setJoinCode(newUniqueCode(venue.getName()));
        return toResponse(venue);
    }

    /** What staff typed → the stored form: upper case, no spaces, dash kept. */
    public static String normalize(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    String newUniqueCode(String venueName) {
        String prefix = prefixOf(venueName);
        for (int i = 0; i < 20; i++) {
            StringBuilder sb = new StringBuilder(prefix).append('-');
            for (int k = 0; k < RANDOM_LENGTH; k++) {
                sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
            }
            String code = sb.toString();
            if (!venueRepository.existsByJoinCode(code)) return code;
        }
        throw new IllegalStateException("Could not generate a unique venue join code");
    }

    // "Docker Dorćol" → "DOCKER"; Serbian letters folded to ASCII (Đ has no decomposition).
    static String prefixOf(String venueName) {
        String s = venueName == null ? "" : venueName.replace("Đ", "DJ").replace("đ", "dj");
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        String firstWord = s.trim().split("\\s+")[0].toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        if (firstWord.isEmpty()) return "LOKAL";
        return firstWord.length() > MAX_PREFIX ? firstWord.substring(0, MAX_PREFIX) : firstWord;
    }

    private Venue findForTenant(UUID tenantId, UUID venueId) {
        return venueRepository.findByIdAndTenantId(venueId, tenantId)
                .orElseThrow(() -> new NotFoundException("Venue not found"));
    }

    private static VenueJoinCodeResponse toResponse(Venue v) {
        return new VenueJoinCodeResponse(v.getId(), v.getName(), v.getJoinCode());
    }
}
