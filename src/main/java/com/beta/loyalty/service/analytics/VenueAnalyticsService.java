package com.beta.loyalty.service.analytics;

import com.beta.loyalty.domain.analytics.VenueDailyStats;
import com.beta.loyalty.dto.analytics.AnalyticsSummaryResponse;
import com.beta.loyalty.dto.analytics.HeatmapResponse;
import com.beta.loyalty.dto.analytics.RevenueSeriesResponse;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.repository.analytics.VenueDailyStatsRepository;
import com.beta.loyalty.repository.analytics.VenueHourlyStatsRepository;
import com.beta.loyalty.repository.venue.VenueRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Owner analytics that read ONLY the precomputed rollup tables (venue_daily_stats /
 * venue_hourly_stats) - never raw receipts/ledger/redemption rows. See CustomerAnalyticsService
 * for the per-customer/reward endpoints that do hit raw data (and are Redis-cached instead).
 */
@Service
@RequiredArgsConstructor
public class VenueAnalyticsService {

    private final VenueRepository venueRepository;
    private final VenueDailyStatsRepository dailyStatsRepository;
    private final VenueHourlyStatsRepository hourlyStatsRepository;

    @Transactional(readOnly = true)
    public AnalyticsSummaryResponse getSummary(UUID tenantId, UUID venueId, LocalDate from, LocalDate to) {
        requireOwnedVenue(tenantId, venueId);
        validateRange(from, to);

        Totals current = totalsFor(venueId, from, to);

        // Period-over-period: the immediately preceding period of equal length.
        long periodDays = ChronoUnit.DAYS.between(from, to) + 1;
        LocalDate prevTo = from.minusDays(1);
        LocalDate prevFrom = prevTo.minusDays(periodDays - 1);
        Totals previous = totalsFor(venueId, prevFrom, prevTo);

        return new AnalyticsSummaryResponse(
                venueId, from, to,
                current.revenue, current.visitCount, current.uniqueCustomers, current.avgBasket(),
                current.pointsIssued, current.pointsRedeemed,
                new AnalyticsSummaryResponse.Deltas(
                        pctChange(current.revenue, previous.revenue),
                        pctChange(current.visitCount, previous.visitCount),
                        pctChange(current.uniqueCustomers, previous.uniqueCustomers),
                        pctChange(current.avgBasket(), previous.avgBasket()),
                        pctChange(current.pointsIssued, previous.pointsIssued),
                        pctChange(current.pointsRedeemed, previous.pointsRedeemed)
                )
        );
    }

    @Transactional(readOnly = true)
    public RevenueSeriesResponse getRevenueSeries(UUID tenantId, UUID venueId, LocalDate from, LocalDate to, String granularity) {
        requireOwnedVenue(tenantId, venueId);
        validateRange(from, to);
        // Validated up front, not only when there is a row to bucket.
        if (granularity == null || !java.util.Set.of("day", "week", "month").contains(granularity.toLowerCase())) {
            throw new IllegalArgumentException("granularity must be one of: day, week, month");
        }
        granularity = granularity.toLowerCase();

        List<VenueDailyStats> rows = dailyStatsRepository.findByVenueIdAndStatDateBetweenOrderByStatDateAsc(venueId, from, to);

        Map<LocalDate, RevenueSeriesResponse.Point> buckets = new LinkedHashMap<>();
        for (VenueDailyStats row : rows) {
            LocalDate bucketStart = bucketStart(row.getStatDate(), granularity);
            RevenueSeriesResponse.Point existing = buckets.get(bucketStart);
            BigDecimal revenue = (existing == null ? BigDecimal.ZERO : existing.revenue()).add(row.getRevenue());
            long visits = (existing == null ? 0 : existing.visitCount()) + row.getVisitCount();
            buckets.put(bucketStart, new RevenueSeriesResponse.Point(bucketStart, revenue, visits));
        }

        return new RevenueSeriesResponse(venueId, from, to, granularity, new ArrayList<>(buckets.values()));
    }

    @Transactional(readOnly = true)
    public HeatmapResponse getHeatmap(UUID tenantId, UUID venueId, LocalDate from, LocalDate to) {
        requireOwnedVenue(tenantId, venueId);
        validateRange(from, to);

        List<Object[]> rows = hourlyStatsRepository.aggregateByDowAndHour(venueId, from, to);
        List<HeatmapResponse.Cell> cells = rows.stream()
                .map(r -> new HeatmapResponse.Cell(
                        ((Number) r[0]).intValue(),
                        ((Number) r[1]).intValue(),
                        ((Number) r[2]).longValue()))
                .toList();

        return new HeatmapResponse(venueId, from, to, cells);
    }

    private Totals totalsFor(UUID venueId, LocalDate from, LocalDate to) {
        List<VenueDailyStats> rows = dailyStatsRepository.findByVenueIdAndStatDateBetweenOrderByStatDateAsc(venueId, from, to);

        BigDecimal revenue = BigDecimal.ZERO;
        long visitCount = 0, uniqueCustomers = 0, pointsIssued = 0, pointsRedeemed = 0;
        for (VenueDailyStats row : rows) {
            revenue = revenue.add(row.getRevenue());
            visitCount += row.getVisitCount();
            // NOTE: summed across days, not deduplicated across the whole period - a customer
            // visiting on two different days counts twice. A true period-wide distinct count
            // would require raw data or an HLL sketch column, which /summary deliberately
            // avoids (rollup-only, per the performance requirement).
            uniqueCustomers += row.getUniqueCustomers();
            pointsIssued += row.getPointsIssued();
            pointsRedeemed += row.getPointsRedeemed();
        }
        return new Totals(revenue, visitCount, uniqueCustomers, pointsIssued, pointsRedeemed);
    }

    private record Totals(BigDecimal revenue, long visitCount, long uniqueCustomers, long pointsIssued, long pointsRedeemed) {
        BigDecimal avgBasket() {
            return visitCount == 0 ? BigDecimal.ZERO : revenue.divide(BigDecimal.valueOf(visitCount), 2, RoundingMode.HALF_UP);
        }
    }

    private LocalDate bucketStart(LocalDate date, String granularity) {
        return switch (granularity.toLowerCase()) {
            case "week" -> date.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
            case "month" -> date.withDayOfMonth(1);
            case "day" -> date;
            default -> throw new IllegalArgumentException("granularity must be one of: day, week, month");
        };
    }

    private BigDecimal pctChange(BigDecimal current, BigDecimal previous) {
        if (previous == null || previous.compareTo(BigDecimal.ZERO) == 0) return null;
        return current.subtract(previous)
                .divide(previous, 4, RoundingMode.HALF_UP)
                .multiply(BigDecimal.valueOf(100))
                .setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal pctChange(long current, long previous) {
        return pctChange(BigDecimal.valueOf(current), BigDecimal.valueOf(previous));
    }

    private void validateRange(LocalDate from, LocalDate to) {
        if (from == null || to == null) throw new IllegalArgumentException("from and to are required");
        if (from.isAfter(to)) throw new IllegalArgumentException("from must not be after to");
    }

    private void requireOwnedVenue(UUID tenantId, UUID venueId) {
        venueRepository.findByIdAndTenantId(venueId, tenantId)
                .orElseThrow(() -> new NotFoundException("Venue not found"));
    }
}
