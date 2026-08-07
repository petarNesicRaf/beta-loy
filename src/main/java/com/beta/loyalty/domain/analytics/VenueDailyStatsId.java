package com.beta.loyalty.domain.analytics;

import java.io.Serializable;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

// IdClass for VenueDailyStats' composite PK (venue_id, stat_date). Field names/types must
// match the @Id fields on the entity exactly - see VenueDailyStats.
public class VenueDailyStatsId implements Serializable {
    private UUID venueId;
    private LocalDate statDate;

    public VenueDailyStatsId() {}

    public VenueDailyStatsId(UUID venueId, LocalDate statDate) {
        this.venueId = venueId;
        this.statDate = statDate;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof VenueDailyStatsId that)) return false;
        return Objects.equals(venueId, that.venueId) && Objects.equals(statDate, that.statDate);
    }

    @Override
    public int hashCode() {
        return Objects.hash(venueId, statDate);
    }
}
