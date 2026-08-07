package com.beta.loyalty.repository.analytics;

import com.beta.loyalty.domain.analytics.VenueHourlyStats;
import com.beta.loyalty.domain.analytics.VenueHourlyStatsId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface VenueHourlyStatsRepository extends JpaRepository<VenueHourlyStats, VenueHourlyStatsId> {

    // Same idempotent-UPSERT shape as VenueDailyStatsRepository.upsertDay, bucketed by hour of
    // the receipt's issued_at instead of the whole day. Only writes rows for hours that
    // actually had a visit that day - a venue with zero traffic in a given hour simply has no
    // row for it, which the /heatmap read treats as zero.
    @Modifying
    @Transactional
    @Query(nativeQuery = true, value = """
        WITH hourly AS (
            SELECT c.venue_id,
                   EXTRACT(HOUR FROM r.issued_at)::int AS hour_of_day,
                   COUNT(*) AS visit_count
            FROM receipt_claims c
            JOIN receipts r ON r.id = c.receipt_id
            WHERE c.status = 'FINALIZED' AND r.status = 'VALID'
              AND r.issued_at >= :dayStart AND r.issued_at < :dayEnd
            GROUP BY c.venue_id, EXTRACT(HOUR FROM r.issued_at)
        )
        INSERT INTO venue_hourly_stats (venue_id, stat_date, hour_of_day, visit_count)
        SELECT venue_id, CAST(:statDate AS date), hour_of_day, visit_count
        FROM hourly
        ON CONFLICT (venue_id, stat_date, hour_of_day) DO UPDATE SET
            visit_count = EXCLUDED.visit_count
        """)
    void upsertDay(@Param("statDate") LocalDate statDate,
                    @Param("dayStart") OffsetDateTime dayStart,
                    @Param("dayEnd") OffsetDateTime dayEnd);

    // One row per (day-of-week 0=Sunday..6=Saturday, hour) already summed across the range -
    // the /heatmap endpoint just reshapes this into its matrix, no further aggregation needed.
    @Query(nativeQuery = true, value = """
        SELECT EXTRACT(DOW FROM stat_date)::int AS dow, hour_of_day AS hour, SUM(visit_count) AS total
        FROM venue_hourly_stats
        WHERE venue_id = :venueId AND stat_date >= :from AND stat_date <= :to
        GROUP BY EXTRACT(DOW FROM stat_date), hour_of_day
        """)
    List<Object[]> aggregateByDowAndHour(@Param("venueId") UUID venueId,
                                          @Param("from") LocalDate from,
                                          @Param("to") LocalDate to);
}
