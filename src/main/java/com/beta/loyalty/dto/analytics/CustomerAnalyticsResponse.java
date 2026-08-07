package com.beta.loyalty.dto.analytics;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record CustomerAnalyticsResponse(
        UUID venueId,
        LocalDate from,
        LocalDate to,
        long newCustomers,
        long returningCustomers,
        List<FrequencyBucket> visitFrequency
) {
    public record FrequencyBucket(String label, long customerCount) {}
}
