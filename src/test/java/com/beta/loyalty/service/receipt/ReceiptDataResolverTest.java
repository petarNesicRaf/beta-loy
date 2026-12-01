package com.beta.loyalty.service.receipt;

import com.beta.loyalty.config.ReceiptProperties;
import com.beta.loyalty.exception.ConflictException;
import com.beta.loyalty.service.receipt.fiscal.FiscalReceipt;
import com.beta.loyalty.service.receipt.fiscal.SufFiscalReceiptClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReceiptDataResolverTest {

    private static final String QR = "https://suf.purs.gov.rs/v/?vl=AzNYN1ZON1gy";
    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

    private SufFiscalReceiptClient sufClient;

    @BeforeEach
    void setUp() {
        sufClient = mock(SufFiscalReceiptClient.class);
    }

    private ReceiptDataResolver resolver(boolean manualEntryEnabled) {
        return new ReceiptDataResolver(sufClient, new ReceiptProperties(manualEntryEnabled, 72),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static FiscalReceipt fiscal(boolean valid, int invoiceType, int transactionType, OffsetDateTime issuedAt) {
        return new FiscalReceipt(valid, "103915893", "MOJ KIOSK DOO BEOGRAD", "1289007-BG287", "Bul despota Stefana",
                "BEOGRAD", "3X7VN7X2-3X7VN7X2-2485", issuedAt, new BigDecimal("110.0"), invoiceType, transactionType,
                List.of());
    }

    private static FiscalReceipt normalSale() {
        return fiscal(true, 0, 0, OffsetDateTime.parse("2026-12-01T11:01:38Z"));
    }

    @Test
    void qrCode_usesTaxAdministrationData_andIgnoresClientFields() {
        when(sufClient.fetch(QR)).thenReturn(normalSale());

        var data = resolver(false).resolve(QR, "999999999", OffsetDateTime.parse("2020-01-01T00:00:00Z"),
                new BigDecimal("99999"), "EUR", "fake-id");

        assertThat(data.pib()).isEqualTo("103915893");
        assertThat(data.amount()).isEqualByComparingTo("110");
        assertThat(data.currency()).isEqualTo("RSD");
        assertThat(data.issuedAt()).isEqualTo(OffsetDateTime.parse("2026-12-01T11:01:38Z"));
        assertThat(data.externalReceiptId()).isEqualTo("3X7VN7X2-3X7VN7X2-2485");
        assertThat(data.qrRaw()).isNull();
        assertThat(data.fiscal()).isNotNull();
    }

    @Test
    void qrCode_invalidReceipt_isRejected() {
        when(sufClient.fetch(QR)).thenReturn(fiscal(false, 0, 0, OffsetDateTime.parse("2026-12-01T11:01:38Z")));

        assertThatThrownBy(() -> resolver(false).resolve(QR, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void qrCode_refundOrCopy_isRejected() {
        when(sufClient.fetch(QR)).thenReturn(fiscal(true, 0, 1, OffsetDateTime.parse("2026-12-01T11:01:38Z")));
        assertThatThrownBy(() -> resolver(false).resolve(QR, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);

        when(sufClient.fetch(QR)).thenReturn(fiscal(true, 2, 0, OffsetDateTime.parse("2026-12-01T11:01:38Z")));
        assertThatThrownBy(() -> resolver(false).resolve(QR, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void qrCode_tooOldReceipt_isRejected() {
        when(sufClient.fetch(QR)).thenReturn(fiscal(true, 0, 0, OffsetDateTime.parse("2026-11-28T11:59:00Z")));

        assertThatThrownBy(() -> resolver(false).resolve(QR, null, null, null, null, null))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("72 hours");
    }

    @Test
    void noQrCode_manualEntryDisabled_isRejectedWithoutCallingSuf() {
        assertThatThrownBy(() -> resolver(false).resolve(null, "103915893",
                OffsetDateTime.parse("2026-12-01T11:00:00Z"), new BigDecimal("500"), "RSD", "x"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("QR");
        verifyNoInteractions(sufClient);
    }

    @Test
    void noQrCode_manualEntryEnabled_usesClientFields() {
        var data = resolver(true).resolve("some-other-qr", "103915893",
                OffsetDateTime.parse("2026-12-01T11:00:00Z"), new BigDecimal("500"), "RSD", "x");

        assertThat(data.amount()).isEqualByComparingTo("500");
        assertThat(data.qrRaw()).isEqualTo("some-other-qr");
        assertThat(data.fiscal()).isNull();
        verifyNoInteractions(sufClient);
    }

    @Test
    void manualEntry_stillValidatesRequiredFields() {
        assertThatThrownBy(() -> resolver(true).resolve(null, "103915893", null, new BigDecimal("500"), "RSD", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("issuedAt");
    }
}
