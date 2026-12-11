package com.beta.loyalty.repository.notification;

import com.beta.loyalty.domain.DeviceToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeviceTokenRepository extends JpaRepository<DeviceToken, UUID> {

    Optional<DeviceToken> findByToken(String token);

    List<DeviceToken> findAllByCustomer_IdOrderByLastSeenAtDesc(UUID customerId);

    List<DeviceToken> findAllByStaffUser_IdOrderByLastSeenAtDesc(UUID staffUserId);

    @Transactional
    @Modifying
    @Query("delete from DeviceToken d where d.token in :tokens")
    int deleteByTokenIn(@Param("tokens") Collection<String> tokens);

    @Transactional
    @Modifying
    @Query("delete from DeviceToken d where d.customer.id = :customerId")
    int deleteAllByCustomerId(@Param("customerId") UUID customerId);

    @Transactional
    @Modifying
    @Query("delete from DeviceToken d where d.staffUser.id = :staffUserId")
    int deleteAllByStaffUserId(@Param("staffUserId") UUID staffUserId);

    // FCM treats tokens unused for ~2 months as stale; we drop ours after the configured age.
    @Transactional
    @Modifying
    @Query("delete from DeviceToken d where d.lastSeenAt < :cutoff")
    int deleteNotSeenSince(@Param("cutoff") OffsetDateTime cutoff);
}
