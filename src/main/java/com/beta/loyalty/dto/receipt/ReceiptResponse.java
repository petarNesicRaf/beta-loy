package com.beta.loyalty.dto.receipt;

import com.beta.loyalty.domain.Receipt;
import com.beta.loyalty.domain.enums.ReceiptStatus;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record ReceiptResponse(
        UUID id,
        UUID venueId,
        String externalReceiptId,
        BigDecimal amount,
        String currency,
        OffsetDateTime issuedAt,
        ReceiptStatus status,
        // Only on the void response: points taken back from customers, and points that could not
        // be taken back because they had already been spent. null elsewhere.
        Long pointsReversed,
        Long pointsNotReversed
) {
    public static ReceiptResponse from(Receipt r) {
        return voided(r, null, null);
    }

    public static ReceiptResponse voided(Receipt r, Long reversed, Long notReversed) {
        return new ReceiptResponse(
                r.getId(),
                r.getVenue().getId(),
                r.getExternalReceiptId(),
                r.getAmount(),
                r.getCurrency(),
                r.getIssuedAt(),
                r.getStatus(),
                reversed,
                notReversed
        );
    }
}
