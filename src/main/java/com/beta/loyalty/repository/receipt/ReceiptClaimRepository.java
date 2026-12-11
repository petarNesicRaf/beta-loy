package com.beta.loyalty.repository.receipt;

import com.beta.loyalty.domain.ReceiptClaim;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReceiptClaimRepository extends JpaRepository<ReceiptClaim, UUID> {
    Optional<ReceiptClaim> findByReceipt_Id(UUID receiptId);

    // Accepting a split share, the expiry sweep and voiding the receipt all lock the claim first,
    // so they can't interleave (accept credited but marked expired, accept after void...).
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from ReceiptClaim c where c.id = :id")
    Optional<ReceiptClaim> findByIdForUpdate(@Param("id") UUID id);

    @Query("select c.id from ReceiptClaim c where c.status = :status and c.createdAt < :cutoff")
    List<UUID> findIdsByStatusAndCreatedAtBefore(@Param("status") com.beta.loyalty.domain.enums.ReceiptClaimStatus status,
                                                 @Param("cutoff") OffsetDateTime cutoff);
    boolean existsByReceipt_Id(UUID receiptId);

    // Split claims still waiting on friends' accept/decline that were created before the cutoff -
    // swept by SplitClaimExpiryJob so points don't hang forever.
    List<ReceiptClaim> findByStatusAndCreatedAtBefore(com.beta.loyalty.domain.enums.ReceiptClaimStatus status,
                                                      OffsetDateTime cutoff);
    Page<ReceiptClaim> findByInitiatorCustomer_IdOrderByCreatedAtDesc(UUID customerId, Pageable pageable);
    Optional<ReceiptClaim> findByIdAndInitiatorCustomer_Id(UUID id, UUID customerId);

    // --- Per-customer analytics (CustomerAnalyticsService) - raw data, Redis-cached by the
    // caller. "A verified visit" = a FINALIZED claim joined to its VALID receipt, bucketed by
    // the receipt's issued_at (see VenueDailyStatsRepository for the same convention). ---

    // One row per customer active in [from, to): their visit count in the window, and whether
    // this is the first time they've EVER visited this venue (no prior claim before `from`).
    @Query(nativeQuery = true, value = """
        WITH activity AS (
            SELECT c.initiator_customer_id AS customer_id, COUNT(*) AS visits
            FROM receipt_claims c
            JOIN receipts r ON r.id = c.receipt_id
            WHERE c.venue_id = :venueId AND c.status = 'FINALIZED' AND r.status = 'VALID'
              AND r.issued_at >= :from AND r.issued_at < :to
            GROUP BY c.initiator_customer_id
        )
        SELECT a.customer_id, a.visits,
               NOT EXISTS (
                   SELECT 1 FROM receipt_claims c2
                   JOIN receipts r2 ON r2.id = c2.receipt_id
                   WHERE c2.venue_id = :venueId AND c2.status = 'FINALIZED' AND r2.status = 'VALID'
                     AND c2.initiator_customer_id = a.customer_id
                     AND r2.issued_at < :from
               ) AS is_new
        FROM activity a
        """)
    List<Object[]> findCustomerActivity(@Param("venueId") UUID venueId,
                                         @Param("from") OffsetDateTime from,
                                         @Param("to") OffsetDateTime to);

    // Each customer's very first visit month at this venue, restricted to cohorts that started
    // on/after windowStart - the cohort axis of the retention grid.
    @Query(nativeQuery = true, value = """
        SELECT c.initiator_customer_id AS customer_id,
               date_trunc('month', MIN(r.issued_at)) AS cohort_month
        FROM receipt_claims c
        JOIN receipts r ON r.id = c.receipt_id
        WHERE c.venue_id = :venueId AND c.status = 'FINALIZED' AND r.status = 'VALID'
        GROUP BY c.initiator_customer_id
        HAVING date_trunc('month', MIN(r.issued_at)) >= :windowStart
        """)
    List<Object[]> findCohortFirstVisitMonths(@Param("venueId") UUID venueId,
                                               @Param("windowStart") OffsetDateTime windowStart);

    // Every (customer, month) pair in which that customer visited at least once, since
    // windowStart - the "was this cohort member retained in month X" axis.
    @Query(nativeQuery = true, value = """
        SELECT DISTINCT c.initiator_customer_id AS customer_id,
               date_trunc('month', r.issued_at) AS active_month
        FROM receipt_claims c
        JOIN receipts r ON r.id = c.receipt_id
        WHERE c.venue_id = :venueId AND c.status = 'FINALIZED' AND r.status = 'VALID'
          AND r.issued_at >= :windowStart
        """)
    List<Object[]> findActiveMonthsSince(@Param("venueId") UUID venueId,
                                          @Param("windowStart") OffsetDateTime windowStart);

    // Customers whose last-ever visit to this venue was before cutoff - i.e. at risk/lapsed.
    @Query(nativeQuery = true, value = """
        SELECT c.initiator_customer_id AS customer_id, MAX(r.issued_at) AS last_visit
        FROM receipt_claims c
        JOIN receipts r ON r.id = c.receipt_id
        WHERE c.venue_id = :venueId AND c.status = 'FINALIZED' AND r.status = 'VALID'
        GROUP BY c.initiator_customer_id
        HAVING MAX(r.issued_at) < :cutoff
        ORDER BY last_visit ASC
        """)
    List<Object[]> findLapsedCustomers(@Param("venueId") UUID venueId,
                                        @Param("cutoff") OffsetDateTime cutoff);
}
