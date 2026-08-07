package com.beta.loyalty.dto.analytics;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record LapsedCustomersResponse(
        UUID venueId,
        int days,
        long count,
        List<LapsedCustomer> customers
) {
    public record LapsedCustomer(
            UUID customerId,
            String displayName,
            String email,
            LocalDate lastVisitDate,
            long daysSinceLastVisit
    ) {}
}
