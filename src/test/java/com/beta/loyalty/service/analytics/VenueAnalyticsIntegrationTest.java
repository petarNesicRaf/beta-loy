package com.beta.loyalty.service.analytics;

import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.Receipt;
import com.beta.loyalty.domain.ReceiptClaim;
import com.beta.loyalty.domain.RedemptionRequest;
import com.beta.loyalty.domain.Reward;
import com.beta.loyalty.domain.Tenant;
import com.beta.loyalty.domain.Venue;
import com.beta.loyalty.domain.analytics.VenueDailyStats;
import com.beta.loyalty.domain.enums.CustomerStatus;
import com.beta.loyalty.domain.enums.ReceiptClaimStatus;
import com.beta.loyalty.domain.enums.ReceiptStatus;
import com.beta.loyalty.domain.enums.RedemptionStatus;
import com.beta.loyalty.domain.enums.RewardStatus;
import com.beta.loyalty.domain.enums.TenantStatus;
import com.beta.loyalty.domain.enums.VenueStatus;
import com.beta.loyalty.domain.enums.VenueType;
import com.beta.loyalty.dto.analytics.AnalyticsSummaryResponse;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.repository.customer.CustomerRepository;
import com.beta.loyalty.repository.receipt.ReceiptClaimRepository;
import com.beta.loyalty.repository.receipt.ReceiptRepository;
import com.beta.loyalty.repository.redemption.RedemptionRequestRepository;
import com.beta.loyalty.repository.reward.RewardRepository;
import com.beta.loyalty.repository.tenant.TenantRepository;
import com.beta.loyalty.repository.venue.VenueRepository;
import com.beta.loyalty.repository.analytics.VenueDailyStatsRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Real Postgres, no mocks - the behavior under test IS the SQL (UPSERT idempotency, date_trunc/
 * EXTRACT(DOW) bucketing), so a mocked repository would test nothing meaningful here.
 */
@SpringBootTest
class VenueAnalyticsIntegrationTest {

    private static final ZoneId ZONE = ZoneId.of("Europe/Belgrade");

    @Autowired private TenantRepository tenantRepository;
    @Autowired private VenueRepository venueRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private ReceiptRepository receiptRepository;
    @Autowired private ReceiptClaimRepository receiptClaimRepository;
    @Autowired private RedemptionRequestRepository redemptionRequestRepository;
    @Autowired private RewardRepository rewardRepository;
    @Autowired private VenueDailyStatsRepository dailyStatsRepository;
    @Autowired private VenueStatsRollupService rollupService;
    @Autowired private VenueAnalyticsService venueAnalyticsService;
    @Autowired private JdbcTemplate jdbc;

    private final String runId = UUID.randomUUID().toString().substring(0, 8);
    private final List<UUID> venueIds = new ArrayList<>();
    private final List<UUID> tenantIds = new ArrayList<>();
    private final List<UUID> customerIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (UUID venueId : venueIds) {
            jdbc.update("DELETE FROM redemption_requests WHERE venue_id = ?", venueId);
            jdbc.update("DELETE FROM receipt_claims WHERE venue_id = ?", venueId);
            jdbc.update("DELETE FROM receipts WHERE venue_id = ?", venueId);
            jdbc.update("DELETE FROM rewards WHERE venue_id = ?", venueId);
            jdbc.update("DELETE FROM venue_hourly_stats WHERE venue_id = ?", venueId);
            jdbc.update("DELETE FROM venue_daily_stats WHERE venue_id = ?", venueId);
            jdbc.update("DELETE FROM venues WHERE id = ?", venueId);
        }
        for (UUID customerId : customerIds) {
            jdbc.update("DELETE FROM customers WHERE id = ?", customerId);
        }
        for (UUID tenantId : tenantIds) {
            jdbc.update("DELETE FROM tenants WHERE id = ?", tenantId);
        }
    }

    @Test
    void rollupIsIdempotent_reRunningTheSameDayOverwritesInPlace() {
        Tenant tenant = tenant();
        Venue venue = venue(tenant);
        Customer returning = customer("ret");
        Customer brandNew = customer("new");

        LocalDate day = LocalDate.now(ZONE).minusDays(10);
        // returning's history: a visit long before `day`, so today's visit is NOT their first.
        visit(returning, venue, tenant, day.minusDays(20).atTime(12, 0), new BigDecimal("500.00"), 5);
        visit(returning, venue, tenant, day.atTime(9, 0), new BigDecimal("1000.00"), 10);
        visit(returning, venue, tenant, day.atTime(19, 0), new BigDecimal("2000.00"), 20);
        visit(brandNew, venue, tenant, day.atTime(14, 0), new BigDecimal("1500.00"), 15);

        Reward reward = reward(venue);
        redemption(returning, venue, tenant, reward, day.atTime(11, 0),
                day.atTime(11, 5), day.atTime(11, 10), RedemptionStatus.FULFILLED, 50);

        rollupService.computeAndUpsertDay(day);
        VenueDailyStats first = singleRow(venue.getId(), day);
        assertRollup(first, day, "4500.00", 3, 2, 1, 45, 50, 1);

        // Re-run for the exact same day - must overwrite, not duplicate.
        rollupService.computeAndUpsertDay(day);
        List<VenueDailyStats> rows = dailyStatsRepository.findByVenueIdAndStatDateBetweenOrderByStatDateAsc(venue.getId(), day, day);
        assertThat(rows).hasSize(1);
        assertRollup(rows.get(0), day, "4500.00", 3, 2, 1, 45, 50, 1);
    }

    @Test
    void backfillReproducesCorrectTotalsPerDay() {
        Tenant tenant = tenant();
        Venue venue = venue(tenant);
        Customer c1 = customer("b1");
        Customer c2 = customer("b2");

        LocalDate d0 = LocalDate.now(ZONE).minusDays(30);
        LocalDate d1 = d0.plusDays(1);
        LocalDate d2 = d0.plusDays(2);

        visit(c1, venue, tenant, d0.atTime(10, 0), new BigDecimal("1000.00"), 10); // c1 new on d0
        visit(c1, venue, tenant, d1.atTime(10, 0), new BigDecimal("1000.00"), 10); // c1 returning on d1
        visit(c2, venue, tenant, d2.atTime(10, 0), new BigDecimal("2000.00"), 20); // c2 new on d2

        rollupService.backfill(d0, d2);

        VenueDailyStats row0 = singleRow(venue.getId(), d0);
        assertRollup(row0, d0, "1000.00", 1, 1, 1, 10, 0, 0);

        VenueDailyStats row1 = singleRow(venue.getId(), d1);
        assertRollup(row1, d1, "1000.00", 1, 1, 0, 10, 0, 0);

        VenueDailyStats row2 = singleRow(venue.getId(), d2);
        assertRollup(row2, d2, "2000.00", 1, 1, 1, 20, 0, 0);
    }

    @Test
    void summaryComputesCorrectTotalsAndDeltas() {
        Tenant tenant = tenant();
        Venue venue = venue(tenant);
        Customer c1 = customer("s1");
        Customer c2 = customer("s2");

        LocalDate periodStart = LocalDate.now(ZONE).minusDays(4);
        LocalDate periodEnd = LocalDate.now(ZONE).minusDays(3); // current period: 2 days
        LocalDate prevStart = LocalDate.now(ZONE).minusDays(6);
        LocalDate prevEnd = LocalDate.now(ZONE).minusDays(5);   // previous period: 2 days

        // previous period: 1000 revenue, 1 visit
        visit(c1, venue, tenant, prevStart.atTime(10, 0), new BigDecimal("1000.00"), 10);

        // current period: 3000 revenue, 2 visits, 2 unique customers
        visit(c1, venue, tenant, periodStart.atTime(10, 0), new BigDecimal("1000.00"), 10);
        visit(c2, venue, tenant, periodEnd.atTime(10, 0), new BigDecimal("2000.00"), 20);

        rollupService.backfill(prevStart, periodEnd);

        AnalyticsSummaryResponse summary = venueAnalyticsService.getSummary(tenant.getId(), venue.getId(), periodStart, periodEnd);

        assertThat(summary.revenue()).isEqualByComparingTo("3000.00");
        assertThat(summary.visitCount()).isEqualTo(2);
        assertThat(summary.uniqueCustomers()).isEqualTo(2);
        assertThat(summary.avgBasket()).isEqualByComparingTo("1500.00");
        assertThat(summary.pointsIssued()).isEqualTo(30);

        // revenue: (3000-1000)/1000 * 100 = 200%
        assertThat(summary.deltas().revenueChangePct()).isEqualByComparingTo("200.00");
        // visits: (2-1)/1 * 100 = 100%
        assertThat(summary.deltas().visitCountChangePct()).isEqualByComparingTo("100.00");
    }

    @Test
    void crossTenantAccessIsRejected() {
        Tenant ownerTenant = tenant();
        Tenant otherTenant = tenant();
        Venue otherVenue = venue(otherTenant);

        assertThatThrownBy(() -> venueAnalyticsService.getSummary(
                ownerTenant.getId(), otherVenue.getId(), LocalDate.now(ZONE).minusDays(1), LocalDate.now(ZONE)))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void emptyRangeReturnsZeros_notAnError() {
        Tenant tenant = tenant();
        Venue venue = venue(tenant);

        AnalyticsSummaryResponse summary = venueAnalyticsService.getSummary(
                tenant.getId(), venue.getId(), LocalDate.now(ZONE).minusDays(5), LocalDate.now(ZONE));

        assertThat(summary.revenue()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(summary.visitCount()).isZero();
        assertThat(summary.uniqueCustomers()).isZero();
        assertThat(summary.avgBasket()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(summary.pointsIssued()).isZero();
        assertThat(summary.pointsRedeemed()).isZero();
        // No prior-period baseline either -> deltas are null, not NaN/infinite/an exception.
        assertThat(summary.deltas().revenueChangePct()).isNull();
    }

    // --- fixtures ---

    private void assertRollup(VenueDailyStats row, LocalDate expectedDate, String revenue,
                               long visits, long uniqueCustomers, long newCustomers,
                               long pointsIssued, long pointsRedeemed, long fulfilled) {
        assertThat(row.getStatDate()).isEqualTo(expectedDate);
        assertThat(row.getRevenue()).isEqualByComparingTo(revenue);
        assertThat(row.getVisitCount()).isEqualTo(visits);
        assertThat(row.getUniqueCustomers()).isEqualTo(uniqueCustomers);
        assertThat(row.getNewCustomers()).isEqualTo(newCustomers);
        assertThat(row.getPointsIssued()).isEqualTo(pointsIssued);
        assertThat(row.getPointsRedeemed()).isEqualTo(pointsRedeemed);
        assertThat(row.getRedemptionsFulfilled()).isEqualTo(fulfilled);
    }

    private VenueDailyStats singleRow(UUID venueId, LocalDate date) {
        List<VenueDailyStats> rows = dailyStatsRepository.findByVenueIdAndStatDateBetweenOrderByStatDateAsc(venueId, date, date);
        assertThat(rows).hasSize(1);
        return rows.get(0);
    }

    private Tenant tenant() {
        Tenant t = new Tenant();
        t.setName("Analytics Test Tenant " + runId + "-" + tenantIds.size());
        t.setStatus(TenantStatus.ACTIVE);
        t = tenantRepository.save(t);
        tenantIds.add(t.getId());
        return t;
    }

    private Venue venue(Tenant tenant) {
        Venue v = new Venue();
        v.setTenant(tenant);
        v.setName("Analytics Test Venue " + runId + "-" + venueIds.size());
        v.setCountry("RS");
        v.setStatus(VenueStatus.ACTIVE);
        v.setType(VenueType.DEFAULT);
        v = venueRepository.save(v);
        venueIds.add(v.getId());
        return v;
    }

    private Customer customer(String suffix) {
        Customer c = new Customer();
        c.setEmail("analytics-" + suffix + "-" + runId + "@example.com");
        c.setUsername("analytics" + suffix + runId);
        c.setPasswordHash("x");
        c.setStatus(CustomerStatus.ACTIVE);
        c = customerRepository.save(c);
        customerIds.add(c.getId());
        return c;
    }

    private Reward reward(Venue venue) {
        Reward r = new Reward();
        r.setVenue(venue);
        r.setName("Test Reward");
        r.setPointsCost(50);
        r.setStatus(RewardStatus.ACTIVE);
        return rewardRepository.save(r);
    }

    private void visit(Customer customer, Venue venue, Tenant tenant, java.time.LocalDateTime issuedAtLocal,
                        BigDecimal amount, long points) {
        OffsetDateTime issuedAt = issuedAtLocal.atZone(ZONE).toOffsetDateTime();

        Receipt receipt = new Receipt();
        receipt.setVenue(venue);
        receipt.setTenantId(tenant.getId());
        receipt.setReceiptHash(UUID.randomUUID().toString());
        receipt.setIssuedAt(issuedAt);
        receipt.setAmount(amount);
        receipt.setCurrency("RSD");
        receipt.setStatus(ReceiptStatus.VALID);
        receipt = receiptRepository.save(receipt);

        ReceiptClaim claim = new ReceiptClaim();
        claim.setTenantId(tenant.getId());
        claim.setVenue(venue);
        claim.setReceipt(receipt);
        claim.setInitiatorCustomer(customer);
        claim.setStatus(ReceiptClaimStatus.FINALIZED);
        claim.setCalculatedPointsTotal(points);
        claim.setFinalizedAt(issuedAt);
        receiptClaimRepository.save(claim);
    }

    private void redemption(Customer customer, Venue venue, Tenant tenant, Reward reward,
                             java.time.LocalDateTime requestedAtLocal, java.time.LocalDateTime approvedAtLocal,
                             java.time.LocalDateTime fulfilledAtLocal, RedemptionStatus status, long pointsCost) {
        OffsetDateTime requestedAt = requestedAtLocal.atZone(ZONE).toOffsetDateTime();
        RedemptionRequest rr = new RedemptionRequest();
        rr.setTenantId(tenant.getId());
        rr.setVenue(venue);
        rr.setCustomer(customer);
        rr.setReward(reward);
        rr.setPointsCostSnapshot(pointsCost);
        rr.setStatus(status);
        rr.setRequestedAt(requestedAt);
        rr.setExpiresAt(requestedAt.plusDays(1));
        rr.setApprovedAt(approvedAtLocal == null ? null : approvedAtLocal.atZone(ZONE).toOffsetDateTime());
        rr.setFulfilledAt(fulfilledAtLocal == null ? null : fulfilledAtLocal.atZone(ZONE).toOffsetDateTime());
        rr.setIdempotencyKey(UUID.randomUUID().toString());
        redemptionRequestRepository.save(rr);
    }
}
