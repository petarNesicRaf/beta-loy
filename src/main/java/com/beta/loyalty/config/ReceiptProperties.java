package com.beta.loyalty.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param manualEntryEnabled accept receipts typed in by the client (pib/amount/issuedAt) instead
 *                           of a fiscal QR code. Dev/test only - the client could invent any amount.
 * @param maxAgeHours        how old a scanned receipt may be and still earn points
 */
@ConfigurationProperties(prefix = "app.receipts")
public record ReceiptProperties(boolean manualEntryEnabled, long maxAgeHours) {
    public ReceiptProperties {
        if (maxAgeHours <= 0) maxAgeHours = 72;
    }
}
