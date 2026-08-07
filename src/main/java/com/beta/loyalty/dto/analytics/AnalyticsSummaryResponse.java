package com.beta.loyalty.dto.analytics;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record AnalyticsSummaryResponse(
        UUID venueId,
        LocalDate from,
        LocalDate to,
        BigDecimal revenue,
        long visitCount,
        long uniqueCustomers,
        BigDecimal avgBasket, // revenue / visitCount; zero when visitCount is zero
        long pointsIssued,
        long pointsRedeemed,
        Deltas deltas
) {
    // Percent change vs. the immediately preceding period of equal length. Null means "no
    // baseline" (previous period was zero) rather than a misleading infinite/undefined percent.
    public record Deltas(
            BigDecimal revenueChangePct,
            BigDecimal visitCountChangePct,
            BigDecimal uniqueCustomersChangePct,
            BigDecimal avgBasketChangePct,
            BigDecimal pointsIssuedChangePct,
            BigDecimal pointsRedeemedChangePct
    ) {}
}
