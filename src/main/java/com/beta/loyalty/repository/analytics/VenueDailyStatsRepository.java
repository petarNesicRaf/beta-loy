package com.beta.loyalty.repository.analytics;

import com.beta.loyalty.domain.analytics.VenueDailyStats;
import com.beta.loyalty.domain.analytics.VenueDailyStatsId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface VenueDailyStatsRepository extends JpaRepository<VenueDailyStats, VenueDailyStatsId> {

    List<VenueDailyStats> findByVenueIdAndStatDateBetweenOrderByStatDateAsc(
            UUID venueId, LocalDate from, LocalDate to);

    // Recomputes ONE calendar day across every venue in a single set-based statement and
    // UPSERTs it - PK (venue_id, stat_date) makes this idempotent no matter how many times
    // it's re-run for the same date. Revenue/visits/points_issued/new_customers are sourced
    // from FINALIZED receipt_claims joined to VALID receipts, bucketed by receipts.issued_at
    // (the actual purchase date, not when it was scanned/claimed). points_redeemed keys off
    // approved_at (points are debited at APPROVE time, not FULFILLED); redemptions_fulfilled
    // keys off fulfilled_at. Venues with zero activity that day still get a zero-valued row
    // (LEFT JOIN + COALESCE), so /summary never has to special-case "no data".
    @Modifying
    @Transactional
    @Query(nativeQuery = true, value = """
        WITH visits AS (
            SELECT c.venue_id,
                   COUNT(*)                                   AS visit_count,
                   COUNT(DISTINCT c.initiator_customer_id)     AS unique_customers,
                   COALESCE(SUM(r.amount), 0)                 AS revenue,
                   COALESCE(SUM(c.calculated_points_total), 0) AS points_issued
            FROM receipt_claims c
            JOIN receipts r ON r.id = c.receipt_id
            WHERE c.status = 'FINALIZED' AND r.status = 'VALID'
              AND r.issued_at >= :dayStart AND r.issued_at < :dayEnd
            GROUP BY c.venue_id
        ),
        new_cust AS (
            SELECT c.venue_id, COUNT(DISTINCT c.initiator_customer_id) AS new_customers
            FROM receipt_claims c
            JOIN receipts r ON r.id = c.receipt_id
            WHERE c.status = 'FINALIZED' AND r.status = 'VALID'
              AND r.issued_at >= :dayStart AND r.issued_at < :dayEnd
              AND NOT EXISTS (
                  SELECT 1 FROM receipt_claims c2
                  JOIN receipts r2 ON r2.id = c2.receipt_id
                  WHERE c2.status = 'FINALIZED' AND r2.status = 'VALID'
                    AND c2.venue_id = c.venue_id
                    AND c2.initiator_customer_id = c.initiator_customer_id
                    AND r2.issued_at < :dayStart
              )
            GROUP BY c.venue_id
        ),
        redeemed AS (
            SELECT venue_id, COALESCE(SUM(points_cost_snapshot), 0) AS points_redeemed
            FROM redemption_requests
            WHERE status IN ('APPROVED', 'FULFILLED')
              AND approved_at >= :dayStart AND approved_at < :dayEnd
            GROUP BY venue_id
        ),
        fulfilled AS (
            SELECT venue_id, COUNT(*) AS redemptions_fulfilled
            FROM redemption_requests
            WHERE status = 'FULFILLED'
              AND fulfilled_at >= :dayStart AND fulfilled_at < :dayEnd
            GROUP BY venue_id
        )
        INSERT INTO venue_daily_stats
            (venue_id, stat_date, revenue, visit_count, unique_customers, new_customers,
             points_issued, points_redeemed, redemptions_fulfilled, updated_at)
        SELECT v.id, CAST(:statDate AS date),
               COALESCE(vi.revenue, 0), COALESCE(vi.visit_count, 0), COALESCE(vi.unique_customers, 0),
               COALESCE(nc.new_customers, 0), COALESCE(vi.points_issued, 0),
               COALESCE(rd.points_redeemed, 0), COALESCE(fu.redemptions_fulfilled, 0), now()
        FROM venues v
        LEFT JOIN visits vi    ON vi.venue_id = v.id
        LEFT JOIN new_cust nc  ON nc.venue_id = v.id
        LEFT JOIN redeemed rd  ON rd.venue_id = v.id
        LEFT JOIN fulfilled fu ON fu.venue_id = v.id
        ON CONFLICT (venue_id, stat_date) DO UPDATE SET
            revenue                = EXCLUDED.revenue,
            visit_count             = EXCLUDED.visit_count,
            unique_customers        = EXCLUDED.unique_customers,
            new_customers           = EXCLUDED.new_customers,
            points_issued           = EXCLUDED.points_issued,
            points_redeemed         = EXCLUDED.points_redeemed,
            redemptions_fulfilled   = EXCLUDED.redemptions_fulfilled,
            updated_at              = EXCLUDED.updated_at
        """)
    void upsertDay(@Param("statDate") LocalDate statDate,
                    @Param("dayStart") java.time.OffsetDateTime dayStart,
                    @Param("dayEnd") java.time.OffsetDateTime dayEnd);
}
