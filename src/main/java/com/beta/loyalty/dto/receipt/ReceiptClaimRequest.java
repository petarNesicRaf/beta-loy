package com.beta.loyalty.dto.receipt;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record ReceiptClaimRequest(
        @NotNull
        UUID venueId,

        String pib,

        // Link from the fiscal receipt's QR code (https://suf.purs.gov.rs/v/?vl=...). When present,
        // the receipt is fetched from the Tax Administration and pib/issuedAt/amount/currency/
        // externalReceiptId are ignored - those are only for manual entry (dev/tests).
        @Size(max = 2048)
        String qrRaw,

        OffsetDateTime issuedAt,

        @Positive
        BigDecimal amount,

        String currency,

        String externalReceiptId
) {
}
