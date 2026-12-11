package com.beta.loyalty.service.analytics;

import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.Reward;
import com.beta.loyalty.dto.analytics.CustomerAnalyticsResponse;
import com.beta.loyalty.dto.analytics.LapsedCustomersResponse;
import com.beta.loyalty.dto.analytics.RetentionResponse;
import com.beta.loyalty.dto.analytics.RewardsAnalyticsResponse;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.repository.customer.CustomerRepository;
import com.beta.loyalty.repository.receipt.ReceiptClaimRepository;
import com.beta.loyalty.repository.redemption.RedemptionRequestRepository;
import com.beta.loyalty.repository.reward.RewardRepository;
import com.beta.loyalty.repository.venue.VenueRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Per-customer/reward owner analytics - deliberately query raw data (ReceiptClaim/Receipt,
 * RedemptionRequest/RedemptionDecision) rather than the daily rollup, because they need
 * per-entity detail (which customers, which rewards) that a daily aggregate can't answer.
 * Kept off the fast path via Redis (~1h TTL, see RedisConfig) instead of a rollup table.
 */
@Service
@RequiredArgsConstructor
public class CustomerAnalyticsService {

    private static final int TOP_REWARDS_LIMIT = 10;

    private final VenueRepository venueRepository;
    private final CustomerRepository customerRepository;
    private final RewardRepository rewardRepository;
    private final ReceiptClaimRepository receiptClaimRepository;
    private final RedemptionRequestRepository redemptionRequestRepository;

    @Value("${app.analytics.zone:Europe/Belgrade}")
    private String zoneId;

    @Cacheable(value = "analytics-customers", key = "#tenantId + ':' + #venueId + ':' + #from + ':' + #to")
    @Transactional(readOnly = true)
    public CustomerAnalyticsResponse getCustomers(UUID tenantId, UUID venueId, LocalDate from, LocalDate to) {
        requireOwnedVenue(tenantId, venueId);
        validateRange(from, to);

        OffsetDateTime fromTs = startOfDay(from);
        OffsetDateTime toTs = startOfDay(to.plusDays(1));

        List<Object[]> rows = receiptClaimRepository.findCustomerActivity(venueId, fromTs, toTs);

        long newCustomers = 0, returningCustomers = 0;
        long oneVisit = 0, twoToThree = 0, fourPlus = 0;
        for (Object[] row : rows) {
            long visits = ((Number) row[1]).longValue();
            boolean isNew = Boolean.TRUE.equals(row[2]);
            if (isNew) newCustomers++; else returningCustomers++;

            if (visits == 1) oneVisit++;
            else if (visits <= 3) twoToThree++;
            else fourPlus++;
        }

        List<CustomerAnalyticsResponse.FrequencyBucket> buckets = List.of(
                new CustomerAnalyticsResponse.FrequencyBucket("1 visit", oneVisit),
                new CustomerAnalyticsResponse.FrequencyBucket("2-3 visits", twoToThree),
                new CustomerAnalyticsResponse.FrequencyBucket("4+ visits", fourPlus)
        );

        return new CustomerAnalyticsResponse(venueId, from, to, newCustomers, returningCustomers, buckets);
    }

    @Cacheable(value = "analytics-retention", key = "#tenantId + ':' + #venueId + ':' + #months")
    @Transactional(readOnly = true)
    public RetentionResponse getRetention(UUID tenantId, UUID venueId, int months) {
        requireOwnedVenue(tenantId, venueId);
        if (months <= 0) throw new IllegalArgumentException("months must be > 0");

        YearMonth currentMonth = YearMonth.now(zone());
        YearMonth windowStartMonth = currentMonth.minusMonths(months - 1L);
        OffsetDateTime windowStart = windowStartMonth.atDay(1).atStartOfDay(zone()).toOffsetDateTime();

        Map<UUID, YearMonth> cohortOf = new HashMap<>();
        for (Object[] row : receiptClaimRepository.findCohortFirstVisitMonths(venueId, windowStart)) {
            cohortOf.put((UUID) row[0], toYearMonth(row[1]));
        }

        Map<UUID, Set<YearMonth>> activeMonthsOf = new HashMap<>();
        for (Object[] row : receiptClaimRepository.findActiveMonthsSince(venueId, windowStart)) {
            activeMonthsOf.computeIfAbsent((UUID) row[0], k -> new HashSet<>()).add(toYearMonth(row[1]));
        }

        Map<YearMonth, List<UUID>> cohorts = new TreeMap<>();
        cohortOf.forEach((customerId, cohortMonth) ->
                cohorts.computeIfAbsent(cohortMonth, k -> new ArrayList<>()).add(customerId));

        List<RetentionResponse.CohortRow> cohortRows = new ArrayList<>();
        for (Map.Entry<YearMonth, List<UUID>> entry : cohorts.entrySet()) {
            YearMonth cohortMonth = entry.getKey();
            List<UUID> members = entry.getValue();
            int maxOffset = (int) ChronoUnit.MONTHS.between(cohortMonth, currentMonth);

            List<Long> retained = new ArrayList<>();
            for (int offset = 0; offset <= maxOffset && offset < months; offset++) {
                YearMonth targetMonth = cohortMonth.plusMonths(offset);
                long count = members.stream()
                        .filter(c -> activeMonthsOf.getOrDefault(c, Set.of()).contains(targetMonth))
                        .count();
                retained.add(count);
            }
            cohortRows.add(new RetentionResponse.CohortRow(cohortMonth, members.size(), retained));
        }

        return new RetentionResponse(venueId, months, cohortRows);
    }

    @Cacheable(value = "analytics-lapsed", key = "#tenantId + ':' + #venueId + ':' + #days")
    @Transactional(readOnly = true)
    public LapsedCustomersResponse getLapsed(UUID tenantId, UUID venueId, int days) {
        requireOwnedVenue(tenantId, venueId);
        if (days <= 0) throw new IllegalArgumentException("days must be > 0");

        OffsetDateTime cutoff = OffsetDateTime.now(zone()).minusDays(days);
        List<Object[]> rows = receiptClaimRepository.findLapsedCustomers(venueId, cutoff);

        List<UUID> customerIds = rows.stream().map(r -> (UUID) r[0]).toList();
        Map<UUID, Customer> customersById = customerRepository.findAllById(customerIds).stream()
                .collect(Collectors.toMap(Customer::getId, c -> c));

        LocalDate today = LocalDate.now(zone());
        List<LapsedCustomersResponse.LapsedCustomer> customers = new ArrayList<>();
        for (Object[] row : rows) {
            UUID customerId = (UUID) row[0];
            OffsetDateTime lastVisit = toOffsetDateTime(row[1]);
            LocalDate lastVisitDate = lastVisit.atZoneSameInstant(zone()).toLocalDate();
            Customer c = customersById.get(customerId);
            customers.add(new LapsedCustomersResponse.LapsedCustomer(
                    customerId,
                    c != null ? c.getDisplayName() : null,
                    c != null ? c.getEmail() : null,
                    lastVisitDate,
                    ChronoUnit.DAYS.between(lastVisitDate, today)
            ));
        }

        return new LapsedCustomersResponse(venueId, days, customers.size(), customers);
    }

    @Cacheable(value = "analytics-rewards", key = "#tenantId + ':' + #venueId + ':' + #from + ':' + #to")
    @Transactional(readOnly = true)
    public RewardsAnalyticsResponse getRewardsAnalytics(UUID tenantId, UUID venueId, LocalDate from, LocalDate to) {
        requireOwnedVenue(tenantId, venueId);
        validateRange(from, to);

        OffsetDateTime fromTs = startOfDay(from);
        OffsetDateTime toTs = startOfDay(to.plusDays(1));

        List<Object[]> topRows = redemptionRequestRepository.findTopRewards(venueId, fromTs, toTs, TOP_REWARDS_LIMIT);
        List<UUID> rewardIds = topRows.stream().map(r -> (UUID) r[0]).toList();
        Map<UUID, String> rewardNames = rewardRepository.findAllById(rewardIds).stream()
                .collect(Collectors.toMap(Reward::getId, Reward::getName));

        List<RewardsAnalyticsResponse.TopReward> topRewards = topRows.stream()
                .map(r -> {
                    UUID rewardId = (UUID) r[0];
                    return new RewardsAnalyticsResponse.TopReward(
                            rewardId,
                            rewardNames.getOrDefault(rewardId, "(deleted reward)"),
                            ((Number) r[1]).longValue(),
                            ((Number) r[2]).longValue());
                })
                .toList();

        long approved = 0, rejected = 0, decisionsCounted = 0;
        double totalDecisionMinutes = 0;
        for (Object[] row : redemptionRequestRepository.findDecisionStats(venueId, fromTs, toTs)) {
            String decision = String.valueOf(row[0]);
            if ("APPROVE".equals(decision)) approved++;
            else if ("REJECT".equals(decision)) rejected++;

            if (row[1] != null) {
                totalDecisionMinutes += ((Number) row[1]).doubleValue();
                decisionsCounted++;
            }
        }
        long totalDecided = approved + rejected;
        double approvalRate = totalDecided == 0 ? 0.0 : (double) approved / totalDecided;
        double declineRate = totalDecided == 0 ? 0.0 : (double) rejected / totalDecided;
        Double avgDecisionMinutes = decisionsCounted == 0 ? null : totalDecisionMinutes / decisionsCounted;

        return new RewardsAnalyticsResponse(venueId, from, to, topRewards, approvalRate, declineRate, avgDecisionMinutes);
    }

    // --- helpers ---

    private OffsetDateTime startOfDay(LocalDate date) {
        return date.atStartOfDay(zone()).toOffsetDateTime();
    }

    private ZoneId zone() {
        return ZoneId.of(zoneId);
    }

    private YearMonth toYearMonth(Object dbValue) {
        return YearMonth.from(toOffsetDateTime(dbValue).atZoneSameInstant(zone()));
    }

    private OffsetDateTime toOffsetDateTime(Object dbValue) {
        if (dbValue instanceof OffsetDateTime odt) return odt;
        if (dbValue instanceof Instant instant) return instant.atOffset(zone().getRules().getOffset(instant));
        if (dbValue instanceof Timestamp ts) {
            Instant instant = ts.toInstant();
            return instant.atOffset(zone().getRules().getOffset(instant));
        }
        if (dbValue instanceof LocalDateTime ldt) return ldt.atZone(zone()).toOffsetDateTime();
        throw new IllegalStateException("Unexpected timestamp type: " + dbValue.getClass());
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
