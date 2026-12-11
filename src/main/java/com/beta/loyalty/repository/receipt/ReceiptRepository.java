package com.beta.loyalty.repository.receipt;

import com.beta.loyalty.domain.Receipt;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface ReceiptRepository extends JpaRepository<Receipt, UUID> {
    Optional<Receipt> findByVenue_IdAndReceiptHash(UUID venueId, String receiptHash);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select r from Receipt r
        where r.venue.id = :venueId and r.receiptHash = :hash
    """)
    Optional<Receipt> findForUpdate(@Param("venueId") UUID venueId, @Param("hash") String hash);

    // Global dedup for fiscal receipts: the invoice number (requestedBy-signedBy-counter) is unique
    // across the whole Tax Administration, so the same receipt can't be claimed again at another
    // venue of the same chain (which would share the company PIB). See ReceiptClaimService.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Receipt r where r.externalReceiptId = :ext")
    Optional<Receipt> findByExternalReceiptIdForUpdate(@Param("ext") String ext);

    @Query("select r from Receipt r where r.venue.id = :venueId and r.tenantId = :tenantId order by r.issuedAt desc")
    Page<Receipt> findByVenueIdAndTenantId(
            @Param("venueId") UUID venueId,
            @Param("tenantId") UUID tenantId,
            Pageable pageable
    );

    @Query("select r from Receipt r where r.id = :id and r.tenantId = :tenantId")
    Optional<Receipt> findByIdAndTenantId(@Param("id") UUID id, @Param("tenantId") UUID tenantId);

    // Insert-if-absent for a concurrent first scan: the losing insert waits for the winner and
    // then does nothing (instead of a unique violation that would poison the transaction), and
    // the caller locks the row with findForUpdate / findByExternalReceiptIdForUpdate.
    @org.springframework.data.jpa.repository.Modifying
    @Query(nativeQuery = true, value = """
        INSERT INTO receipts (id, tenant_id, venue_id, pib, external_receipt_id, receipt_hash,
                              issued_at, amount, currency, status, created_at, updated_at)
        VALUES (gen_random_uuid(), :tenantId, :venueId, :pib, :ext, :hash,
                :issuedAt, :amount, :currency, 'VALID', now(), now())
        ON CONFLICT DO NOTHING
    """)
    int insertIfAbsent(@Param("tenantId") UUID tenantId, @Param("venueId") UUID venueId,
                       @Param("pib") String pib, @Param("ext") String externalReceiptId,
                       @Param("hash") String hash, @Param("issuedAt") java.time.OffsetDateTime issuedAt,
                       @Param("amount") java.math.BigDecimal amount, @Param("currency") String currency);
}
