package com.beta.loyalty.domain.analytics;

import java.io.Serializable;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

// IdClass for VenueHourlyStats' composite PK (venue_id, stat_date, hour_of_day).
public class VenueHourlyStatsId implements Serializable {
    private UUID venueId;
    private LocalDate statDate;
    private Integer hourOfDay;

    public VenueHourlyStatsId() {}

    public VenueHourlyStatsId(UUID venueId, LocalDate statDate, Integer hourOfDay) {
        this.venueId = venueId;
        this.statDate = statDate;
        this.hourOfDay = hourOfDay;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof VenueHourlyStatsId that)) return false;
        return Objects.equals(venueId, that.venueId)
                && Objects.equals(statDate, that.statDate)
                && Objects.equals(hourOfDay, that.hourOfDay);
    }

    @Override
    public int hashCode() {
        return Objects.hash(venueId, statDate, hourOfDay);
    }
}
