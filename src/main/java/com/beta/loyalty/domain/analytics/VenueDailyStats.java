package com.beta.loyalty.domain.analytics;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

// One row per venue per day. Written ONLY by the nightly rollup job (VenueStatsRollupService) -
// never computed live. Dashboard reads (/summary, /revenue) hit only this table, never raw
// receipts/ledger/redemption rows. Source of truth for "which day": Receipt.issuedAt.
@Getter
@Setter
@Entity
@IdClass(VenueDailyStatsId.class)
@Table(name = "venue_daily_stats")
public class VenueDailyStats {

    @Id
    @Column(name = "venue_id", nullable = false, columnDefinition = "uuid")
    UUID venueId;

    @Id
    @Column(name = "stat_date", nullable = false)
    LocalDate statDate;

    @Column(nullable = false, precision = 14, scale = 2)
    BigDecimal revenue = BigDecimal.ZERO;

    @Column(nullable = false)
    long visitCount = 0;

    @Column(nullable = false)
    long uniqueCustomers = 0;

    // Customers whose first-ever verified visit at this venue fell on statDate.
    @Column(nullable = false)
    long newCustomers = 0;

    @Column(nullable = false)
    long pointsIssued = 0;

    @Column(nullable = false)
    long pointsRedeemed = 0;

    @Column(nullable = false)
    long redemptionsFulfilled = 0;

    // Bookkeeping only (not a dashboard metric) - lets an operator see rollup freshness.
    @Column(nullable = false, columnDefinition = "timestamptz")
    OffsetDateTime updatedAt = OffsetDateTime.now();
}
