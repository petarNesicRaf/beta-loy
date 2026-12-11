package com.beta.loyalty.repository.points;

import com.beta.loyalty.domain.PointsAccount;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PointsAccountRepository extends JpaRepository<PointsAccount, UUID> {
    Optional<PointsAccount> findByCustomerIdAndVenueId(UUID customerId, UUID venueId);
    @Query("""
        SELECT pa.currentBalance
        FROM PointsAccount pa
        WHERE pa.customer.id = :customerId
          AND pa.venue.id = :venueId
    """)
    Optional<Long> findBalance(
            @Param("customerId") UUID customerId,
            @Param("venueId") UUID venueId
    );




    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT pa FROM PointsAccount pa
        WHERE pa.customer.id = :customerId AND pa.venue.id = :venueId
    """)
    Optional<PointsAccount> findForUpdate(@Param("customerId") UUID customerId,
                                          @Param("venueId") UUID venueId);



    List<PointsAccount> findByCustomer_IdAndCurrentBalanceGreaterThan(
            UUID customerId,
            long balance
    );

    @Query("SELECT COALESCE(SUM(pa.currentBalance), 0) FROM PointsAccount pa WHERE pa.customer.id = :customerId")
    long sumBalanceByCustomerId(@Param("customerId") UUID customerId);

    @Query("SELECT COUNT(pa) FROM PointsAccount pa WHERE pa.customer.id = :customerId")
    long countByCustomerId(@Param("customerId") UUID customerId);


    // See ReceiptRepository.insertIfAbsent: concurrent first earn at a venue without a unique
    // violation; the caller then locks the row with findForUpdate.
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query(nativeQuery = true, value = """
        INSERT INTO points_accounts (id, customer_id, venue_id, current_balance, version, created_at, updated_at)
        VALUES (gen_random_uuid(), :customerId, :venueId, 0, 0, now(), now())
        ON CONFLICT (customer_id, venue_id) DO NOTHING
    """)
    int insertIfAbsent(@org.springframework.data.repository.query.Param("customerId") UUID customerId,
                       @org.springframework.data.repository.query.Param("venueId") UUID venueId);
}
