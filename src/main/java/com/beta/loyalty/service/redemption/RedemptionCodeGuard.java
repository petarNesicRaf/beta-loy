package com.beta.loyalty.service.redemption;

import com.beta.loyalty.exception.TooManyRequestsException;
import com.beta.loyalty.security.ratelimit.RedisCounter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Makes guessing someone else's 6-digit code impractical. Every scan/typed code that does not land
 * on an active code of the venue counts as a miss, per staff member and per venue (so several
 * staff accounts can't pool their attempts). Past the limit, the scanner is blocked until the
 * window ends. With 10 misses per 10 minutes and a handful of active codes among 1,000,000, a
 * random guess practically never succeeds.
 *
 * Like the rest of the rate limiting it fails OPEN on Redis errors.
 */
@Component
public class RedemptionCodeGuard {

    private static final Logger log = LoggerFactory.getLogger(RedemptionCodeGuard.class);

    private final RedisCounter counter;
    private final int maxMissesPerStaff;
    private final int maxMissesPerVenue;
    private final long windowSeconds;

    public RedemptionCodeGuard(
            RedisCounter counter,
            @Value("${app.redemptions.code-max-misses-per-staff:10}") int maxMissesPerStaff,
            @Value("${app.redemptions.code-max-misses-per-venue:30}") int maxMissesPerVenue,
            @Value("${app.redemptions.code-miss-window-seconds:600}") long windowSeconds) {
        this.counter = counter;
        this.maxMissesPerStaff = maxMissesPerStaff;
        this.maxMissesPerVenue = maxMissesPerVenue;
        this.windowSeconds = windowSeconds;
    }

    /** Throws 429 when this staff member or venue has used up its misses. */
    public void ensureNotBlocked(UUID staffUserId, UUID venueId) {
        try {
            String staffKey = staffKey(staffUserId);
            String venueKey = venueKey(venueId);
            if (counter.get(staffKey) >= maxMissesPerStaff) {
                throw new TooManyRequestsException(RedemptionCodeMessages.TOO_MANY_ATTEMPTS, retryAfter(staffKey));
            }
            if (counter.get(venueKey) >= maxMissesPerVenue) {
                throw new TooManyRequestsException(RedemptionCodeMessages.TOO_MANY_ATTEMPTS, retryAfter(venueKey));
            }
        } catch (TooManyRequestsException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Redemption code guard unavailable, allowing (fail-open): {}", e.getMessage());
        }
    }

    public void recordMiss(UUID staffUserId, UUID venueId) {
        try {
            long staffMisses = counter.increment(staffKey(staffUserId), windowSeconds);
            counter.increment(venueKey(venueId), windowSeconds);
            if (staffMisses == maxMissesPerStaff) {
                // Worth a look for abuse detection: a staff member hammering wrong codes.
                log.warn("Redemption code misses limit reached staffUserId={} venueId={}", staffUserId, venueId);
            }
        } catch (Exception e) {
            log.warn("Redemption code guard unavailable, miss not recorded: {}", e.getMessage());
        }
    }

    private long retryAfter(String key) {
        long ttl = counter.ttlSeconds(key);
        return ttl > 0 ? ttl : windowSeconds;
    }

    private static String staffKey(UUID staffUserId) {
        return "redeem-code-miss:staff:" + staffUserId;
    }

    private static String venueKey(UUID venueId) {
        return "redeem-code-miss:venue:" + venueId;
    }
}
