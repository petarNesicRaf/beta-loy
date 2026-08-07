package com.beta.loyalty.domain.analytics;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.util.UUID;

// One row per venue per day per hour-of-day (0-23). Feeds the /heatmap endpoint: small enough
// to range-filter by stat_date and re-bucket into a day-of-week x hour matrix at read time
// without ever touching raw receipts. Written by the same nightly job as VenueDailyStats.
@Getter
@Setter
@Entity
@IdClass(VenueHourlyStatsId.class)
@Table(name = "venue_hourly_stats")
public class VenueHourlyStats {

    @Id
    @Column(name = "venue_id", nullable = false, columnDefinition = "uuid")
    UUID venueId;

    @Id
    @Column(name = "stat_date", nullable = false)
    LocalDate statDate;

    @Id
    @Column(name = "hour_of_day", nullable = false)
    Integer hourOfDay;

    @Column(nullable = false)
    long visitCount = 0;
}
