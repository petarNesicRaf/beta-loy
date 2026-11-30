package com.beta.loyalty.dto.receipt;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

// Convenience shape for the mobile "tick your friends" picker: just the receipt plus a flat
// list of friend ids, always split EQUAL. See ReceiptClaimSplitRequest for the CUSTOM-percentage
// version; ReceiptClaimService#claimSplitEqual funnels this into the same underlying logic.
public record ReceiptClaimEqualSplitRequest(
        @NotNull
        UUID venueId,

        @NotBlank
        String pib,

        String qrRaw,

        @NotNull
        OffsetDateTime issuedAt,

        @NotNull @Positive
        BigDecimal amount,

        @NotBlank
        String currency,

        String externalReceiptId,

        // Friends to split with (ticked in the app). The initiator is implicit - not listed
        // here - and receives whatever share is left over after the equal split.
        @NotEmpty @Size(max = 20)
        List<@NotNull UUID> friendIds
) {
}
