package com.beta.loyalty.service.receipt.fiscal;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * A fiscal receipt as verified by the Tax Administration (SUF / PURS), i.e. what
 * https://suf.purs.gov.rs/v/?vl=... reports for the QR code printed on the receipt.
 *
 * @param pib            seller's tax ID (PIB)
 * @param locationName   business premise ("poslovni prostor") code, e.g. "1289007-BG287" -
 *                       tells apart the locations of one company sharing a PIB
 * @param invoiceNumber  globally unique receipt number, e.g. "3X7VN7X2-3X7VN7X2-2485"
 * @param issuedAt       time the fiscal device signed the receipt (sdcTime)
 * @param invoiceType    0 Normal, 1 ProForma, 2 Copy, 3 Training, 4 Advance
 * @param transactionType 0 Sale, 1 Refund
 */
public record FiscalReceipt(
        boolean valid,
        String pib,
        String businessName,
        String locationName,
        String address,
        String city,
        String invoiceNumber,
        OffsetDateTime issuedAt,
        BigDecimal totalAmount,
        int invoiceType,
        int transactionType,
        List<Item> items
) {
    public static final int INVOICE_TYPE_NORMAL = 0;
    public static final int TRANSACTION_TYPE_SALE = 0;

    // Only a real ("Normal") sale is a purchase that may earn points - not a copy, pro-forma,
    // training or advance receipt, and not a refund.
    public boolean isNormalSale() {
        return invoiceType == INVOICE_TYPE_NORMAL && transactionType == TRANSACTION_TYPE_SALE;
    }

    public record Item(String name, BigDecimal quantity, BigDecimal unitPrice, BigDecimal totalPrice, String gtin) {}
}
