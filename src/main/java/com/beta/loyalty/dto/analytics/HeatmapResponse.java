package com.beta.loyalty.dto.analytics;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record HeatmapResponse(
        UUID venueId,
        LocalDate from,
        LocalDate to,
        List<Cell> cells
) {
    // dayOfWeek follows Postgres EXTRACT(DOW): 0 = Sunday .. 6 = Saturday.
    public record Cell(int dayOfWeek, int hour, long visitCount) {}
}
