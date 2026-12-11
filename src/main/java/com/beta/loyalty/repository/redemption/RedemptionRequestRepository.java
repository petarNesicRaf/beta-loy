package com.beta.loyalty.repository.redemption;

import com.beta.loyalty.domain.enums.RedemptionStatus;
import com.beta.loyalty.domain.RedemptionRequest;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RedemptionRequestRepository extends JpaRepository<RedemptionRequest, UUID> {
    Optional<RedemptionRequest> findByCustomerIdAndIdempotencyKey(UUID customerId, String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select rr from RedemptionRequest rr where rr.id = :id")
    Optional<RedemptionRequest> findByIdForUpdate(@Param("id") UUID id);

    @Query("""
        select rr from RedemptionRequest rr
        where rr.venue.id = :venueId and rr.status = :status
        order by rr.requestedAt desc
    """)
    List<RedemptionRequest> findByVenueAndStatus(UUID venueId, RedemptionStatus status);

    @Query("""
    select count(rr) from RedemptionRequest rr
    where rr.customer.id = :customerId
      and rr.reward.id = :rewardId
      and rr.status in (:statuses)
      and rr.approvedAt >= :from
      and rr.approvedAt < :to""")
    long countApprovedOrFulfilledInRange(
            @Param("customerId") UUID customerId,
            @Param("rewardId") UUID rewardId,
            @Param("statuses") List<RedemptionStatus> statuses,
            @Param("from") OffsetDateTime from,
            @Param("to") OffsetDateTime to
    );

    @Query("""
    select rr from RedemptionRequest rr
    where rr.venue.id = :venueId
      and rr.status = :status
      and rr.expiresAt > CURRENT_TIMESTAMP
      and rr.code is null
    order by rr.requestedAt desc""")
    // Old queue only: code requests are handled by the scanner and never listed here.
    Page<RedemptionRequest> findActivePendingByVenue(
            @Param("venueId") UUID venueId,
            @Param("status") RedemptionStatus status,
            Pageable pageable
    );

    @Query("""
    select rr from RedemptionRequest rr
    where rr.venue.id        = :venueId
      and rr.venue.tenant.id = :tenantId
      and (:status is null or rr.status = :status)
      and (:from   is null or rr.requestedAt >= :from)
      and (:to     is null or rr.requestedAt <= :to)
    order by rr.requestedAt desc
    """)
    Page<RedemptionRequest> findHistory(
            @Param("venueId")  UUID venueId,
            @Param("tenantId") UUID tenantId,
            @Param("status")   RedemptionStatus status,
            @Param("from")     OffsetDateTime from,
            @Param("to")       OffsetDateTime to,
            Pageable pageable
    );

    @Query("""
    select rr from RedemptionRequest rr
    where rr.id              = :id
      and rr.venue.id        = :venueId
      and rr.venue.tenant.id = :tenantId
    """)
    Optional<RedemptionRequest> findByIdAndVenueIdAndTenantId(
            @Param("id")       UUID id,
            @Param("venueId")  UUID venueId,
            @Param("tenantId") UUID tenantId
    );

    @Query("""
    select rr from RedemptionRequest rr
    where rr.customer.id = :customerId
      and rr.venue.id    = :venueId
    order by rr.requestedAt desc
    """)
    Page<RedemptionRequest> findByCustomerIdAndVenueId(
            @Param("customerId") UUID customerId,
            @Param("venueId")    UUID venueId,
            Pageable pageable
    );

    @Query("""
    select rr from RedemptionRequest rr
    where rr.customer.id = :customerId
    order by rr.requestedAt desc
    """)
    Page<RedemptionRequest> findByCustomerId(
            @Param("customerId") UUID customerId,
            Pageable pageable
    );

    @Query("""
    select rr from RedemptionRequest rr
    where rr.id = :id and rr.customer.id = :customerId
    """)
    Optional<RedemptionRequest> findByIdAndCustomerId(
            @Param("id")         UUID id,
            @Param("customerId") UUID customerId
    );

    @Query("SELECT COUNT(rr) FROM RedemptionRequest rr WHERE rr.customer.id = :customerId AND rr.status = :status")
    long countByCustomerIdAndStatus(
            @Param("customerId") UUID customerId,
            @Param("status")     RedemptionStatus status
    );

    // Guards against spamming the same reward with duplicate pending requests.
    boolean existsByCustomer_IdAndReward_IdAndStatus(UUID customerId, UUID rewardId, RedemptionStatus status);

    // --- Short-code redemption flow ---

    // Is this code currently in use at the venue? Used when generating a unique code.
    boolean existsByVenue_IdAndCodeAndStatus(UUID venueId, String code, RedemptionStatus status);

    // The customer's latest CODE request at a venue (any status), newest first - drives the
    // customer's QR screen and the "one active code per venue" rule. Old-flow requests (no code)
    // are ignored.
    Optional<RedemptionRequest> findFirstByCustomer_IdAndVenue_IdAndCodeIsNotNullOrderByRequestedAtDesc(UUID customerId, UUID venueId);

    // Is this code active at some OTHER venue? Lets staff be told "ne važi u ovom lokalu".
    boolean existsByCodeAndStatusAndVenue_IdNot(String code, RedemptionStatus status, UUID venueId);

    // Look a code up (for the staff preview). Not locked.
    Optional<RedemptionRequest> findFirstByVenue_IdAndCodeOrderByRequestedAtDesc(UUID venueId, String code);

    // Locked lookup of a still-PENDING code, for confirm/reject: two staff scanning the same code
    // serialize here, and the second finds nothing PENDING once the first has decided it.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select rr from RedemptionRequest rr where rr.venue.id = :venueId and rr.code = :code "
            + "and rr.status = com.beta.loyalty.domain.enums.RedemptionStatus.PENDING")
    Optional<RedemptionRequest> findPendingByVenueAndCodeForUpdate(@Param("venueId") UUID venueId, @Param("code") String code);

    // Bulk-expire PENDING requests past their 5-minute window so they don't linger in the table.
    // Own transaction, so RedemptionExpiryJob can catch a failure without a rollback-only outer tx.
    @org.springframework.transaction.annotation.Transactional
    @org.springframework.data.jpa.repository.Modifying
    @Query("update RedemptionRequest rr set rr.status = com.beta.loyalty.domain.enums.RedemptionStatus.EXPIRED "
            + "where rr.status = com.beta.loyalty.domain.enums.RedemptionStatus.PENDING and rr.expiresAt < :now")
    int expireStalePending(@Param("now") OffsetDateTime now);

    // --- Owner-facing rewards analytics (CustomerAnalyticsService) - raw data, Redis-cached
    // by the caller. ---

    // Most-redeemed rewards in [from, to), counting only requests that actually consumed
    // points (APPROVED/FULFILLED - a rejected request never debited anything).
    @Query(nativeQuery = true, value = """
        SELECT reward_id, COUNT(*) AS redemption_count, COALESCE(SUM(points_cost_snapshot), 0) AS points_spent
        FROM redemption_requests
        WHERE venue_id = :venueId
          AND status IN ('APPROVED', 'FULFILLED')
          AND requested_at >= :from AND requested_at < :to
        GROUP BY reward_id
        ORDER BY redemption_count DESC
        LIMIT :limit
        """)
    List<Object[]> findTopRewards(@Param("venueId") UUID venueId,
                                   @Param("from") OffsetDateTime from,
                                   @Param("to") OffsetDateTime to,
                                   @Param("limit") int limit);

    // One row per DECIDED request in [from, to): the decision (APPROVE/REJECT) and how long
    // staff took to decide, in minutes - feeds approval/decline rate and avg decision time.
    @Query(nativeQuery = true, value = """
        SELECT d.decision, EXTRACT(EPOCH FROM (d.decided_at - rr.requested_at)) / 60.0 AS minutes
        FROM redemption_requests rr
        JOIN redemption_decisions d ON d.redemption_request_id = rr.id
        WHERE rr.venue_id = :venueId
          AND rr.requested_at >= :from AND rr.requested_at < :to
        """)
    List<Object[]> findDecisionStats(@Param("venueId") UUID venueId,
                                      @Param("from") OffsetDateTime from,
                                      @Param("to") OffsetDateTime to);
}
