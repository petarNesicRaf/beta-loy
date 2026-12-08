package com.beta.loyalty.service.redemption;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.regex.Pattern;

/**
 * Makes and reads the short redemption codes. Codes are 6 random digits from a SecureRandom (not
 * sequential, not derived from ids), so knowing one code says nothing about another. Guessing is
 * further limited per staff member and per venue by RedemptionCodeGuard.
 */
@Component
public class RedemptionCodeGenerator {

    /** What the QR encodes: this prefix + the 6 digits. Staff may send either form. */
    public static final String QR_PREFIX = "LOYAL-RWD:";

    private static final Pattern SIX_DIGITS = Pattern.compile("\\d{6}");

    private final SecureRandom random = new SecureRandom();

    public String next() {
        return String.format("%06d", random.nextInt(1_000_000));
    }

    public static String qrPayload(String code) {
        return code == null ? null : QR_PREFIX + code;
    }

    /**
     * Accepts what the scanner read ("LOYAL-RWD:123456") or what staff typed ("123 456"), returns
     * the 6 digits, or throws IllegalArgumentException (400) with a message staff can act on.
     */
    public static String normalize(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException(RedemptionCodeMessages.INVALID_FORMAT);
        }
        String s = raw.trim();
        if (s.regionMatches(true, 0, QR_PREFIX, 0, QR_PREFIX.length())) {
            s = s.substring(QR_PREFIX.length());
        }
        s = s.replaceAll("[\\s-]", "");
        if (!SIX_DIGITS.matcher(s).matches()) {
            throw new IllegalArgumentException(RedemptionCodeMessages.INVALID_FORMAT);
        }
        return s;
    }
}
