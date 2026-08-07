package com.beta.loyalty.dto.analytics;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record RevenueSeriesResponse(
        UUID venueId,
        LocalDate from,
        LocalDate to,
        String granularity, // day | week | month
        List<Point> series
) {
    public record Point(LocalDate periodStart, BigDecimal revenue, long visitCount) {}
}
