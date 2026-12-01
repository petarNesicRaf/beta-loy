package com.beta.loyalty.service.receipt;

import com.beta.loyalty.config.ReceiptProperties;
import com.beta.loyalty.exception.ConflictException;
import com.beta.loyalty.service.receipt.fiscal.FiscalReceipt;
import com.beta.loyalty.service.receipt.fiscal.SufFiscalReceiptClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;

/**
 * Turns what the app sent for a receipt claim into receipt data we can trust.
 *
 * A scanned fiscal QR code (qrRaw = SUF link) wins: the receipt is fetched from the Tax
 * Administration and everything - PIB, amount, time, receipt number - comes from there; whatever
 * the client typed into the other fields is ignored. Without a QR code the client-supplied fields
 * are used only while app.receipts.manual-entry-enabled is on (local dev / tests).
 */
@Component
@RequiredArgsConstructor
public class ReceiptDataResolver {

    static final String CURRENCY_RSD = "RSD";

    private final SufFiscalReceiptClient sufClient;
    private final ReceiptProperties props;
    private final Clock clock;

    public VerifiedReceiptData resolve(String qrRaw, String pib, OffsetDateTime issuedAt, BigDecimal amount,
                                       String currency, String externalReceiptId) {
        // svlaci sa suf linka
        if (SufFiscalReceiptClient.isSufLink(qrRaw)) {
            return fromFiscalReceipt(sufClient.fetch(qrRaw));
        }

        //u slucaju da nije u env omoguceno manuelno dodavanje racuna
        if (!props.manualEntryEnabled()) {
            throw new IllegalArgumentException("Scan the QR code on the fiscal receipt");
        }
        return fromManualEntry(qrRaw, pib, issuedAt, amount, currency, externalReceiptId);
    }

    private VerifiedReceiptData fromFiscalReceipt(FiscalReceipt r) {
        if (!r.valid()) {
            throw new IllegalArgumentException("Receipt is not valid according to the Tax Administration");
        }
        if (!r.isNormalSale()) {
            throw new IllegalArgumentException("Only regular sale receipts earn points (not refunds, copies, pro-forma or training receipts)");
        }
        if (r.pib() == null || r.invoiceNumber() == null || r.issuedAt() == null
                || r.totalAmount() == null || r.totalAmount().signum() <= 0) {
            throw new IllegalArgumentException("Receipt is missing required data");
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        if (r.issuedAt().isBefore(now.minus(Duration.ofHours(props.maxAgeHours())))) {
            throw new ConflictException("Receipt is older than " + props.maxAgeHours() + " hours and can no longer be claimed");
        }
        // qrRaw is left out on purpose: the receipt number already identifies the receipt, so the
        // dedup hash stays the same however the client happens to encode the scanned link.
        return new VerifiedReceiptData(r.pib(), r.issuedAt(), r.totalAmount(), CURRENCY_RSD,
                r.invoiceNumber(), null, r);
    }

    private static VerifiedReceiptData fromManualEntry(String qrRaw, String pib, OffsetDateTime issuedAt,
                                                       BigDecimal amount, String currency, String externalReceiptId) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("amount must be > 0");
        }
        if (currency == null || currency.isBlank()) {
            throw new IllegalArgumentException("currency is required");
        }
        if (issuedAt == null) {
            throw new IllegalArgumentException("issuedAt is required");
        }
        if (pib == null || pib.isBlank()) {
            throw new IllegalArgumentException("pib is required");
        }
        return new VerifiedReceiptData(pib, issuedAt, amount, currency, externalReceiptId, qrRaw, null);
    }

    /**
     * @param qrRaw  goes into the dedup hash (manual entry only, see ReceiptHashing)
     * @param fiscal the verified SUF receipt, null for manual entry
     */
    public record VerifiedReceiptData(String pib, OffsetDateTime issuedAt, BigDecimal amount, String currency,
                                      String externalReceiptId, String qrRaw, FiscalReceipt fiscal) {}
}
