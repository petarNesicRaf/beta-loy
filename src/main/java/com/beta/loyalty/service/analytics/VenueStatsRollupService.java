package com.beta.loyalty.service.analytics;

import com.beta.loyalty.repository.analytics.VenueDailyStatsRepository;
import com.beta.loyalty.repository.analytics.VenueHourlyStatsRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/**
 * Computes venue_daily_stats/venue_hourly_stats from raw receipts/receipt_claims/
 * redemption_requests. Raw tables stay the source of truth - this only ever derives from them,
 * never the other way round, so the whole rollup can be safely rebuilt from scratch (see
 * {@link #backfill}) if the aggregation logic changes.
 * <p>
 * Idempotent by construction: both repository upsert queries key on the rollup table's PRIMARY
 * KEY, so re-running the same date always overwrites in place - never duplicates, regardless of
 * call order or how many times it runs.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VenueStatsRollupService {

    private final VenueDailyStatsRepository dailyStatsRepository;
    private final VenueHourlyStatsRepository hourlyStatsRepository;

    @Value("${app.analytics.zone:Europe/Belgrade}")
    private String zoneId;

    // Receipts may be claimed up to 72h after issue; split shares have their own TTL on top.
    @Value("${app.analytics.rollup-recompute-days:7}")
    private int recomputeDays = 7;

    // Single platform-wide business calendar (not per-venue timezone) - see exploration notes:
    // true per-venue-timezone day boundaries would be a materially bigger feature.
    @Scheduled(cron = "${app.analytics.rollup-cron:0 0 3 * * *}", zone = "${app.analytics.zone:Europe/Belgrade}")
    public void runNightly() {
        // A receipt can be claimed days after it was issued (and a split finalizes later still),
        // and days are bucketed by issue date - so the last few days are recomputed every night,
        // not just yesterday. Each day is an idempotent upsert.
        LocalDate yesterday = LocalDate.now(zone()).minusDays(1);
        LocalDate from = yesterday.minusDays(recomputeDays - 1);
        log.info("Venue stats rollup: computing {}..{}", from, yesterday);
        for (LocalDate d = from; !d.isAfter(yesterday); d = d.plusDays(1)) {
            computeAndUpsertDay(d);
        }
        log.info("Venue stats rollup: finished {}..{}", from, yesterday);
    }

    // Recomputes ONE day, across every venue, in two set-based UPSERT statements. Both run in
    // the same transaction so a venue's daily and hourly rows for a date are always consistent
    // with each other.
    @Transactional
    public void computeAndUpsertDay(LocalDate date) {
        ZoneId zone = zone();
        OffsetDateTime dayStart = date.atStartOfDay(zone).toOffsetDateTime();
        OffsetDateTime dayEnd = date.plusDays(1).atStartOfDay(zone).toOffsetDateTime();

        dailyStatsRepository.upsertDay(date, dayStart, dayEnd);
        hourlyStatsRepository.upsertDay(date, dayStart, dayEnd);
    }

    // Safe to call for any date range, in any order, any number of times: each day is an
    // independent idempotent UPSERT. Use this to backfill history for newly-onboarded venues,
    // or to rebuild the entire rollup after changing the aggregation logic above.
    public void backfill(LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("from must not be after to");
        }
        long days = java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1;
        log.info("Venue stats backfill: {} day(s) from {} to {}", days, from, to);
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            computeAndUpsertDay(d);
        }
        log.info("Venue stats backfill: done ({} day(s))", days);
    }

    private ZoneId zone() {
        return ZoneId.of(zoneId);
    }
}
