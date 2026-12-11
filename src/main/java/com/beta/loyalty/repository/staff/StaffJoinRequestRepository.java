package com.beta.loyalty.repository.staff;

import com.beta.loyalty.domain.StaffJoinRequest;
import com.beta.loyalty.domain.enums.StaffJoinRequestStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StaffJoinRequestRepository extends JpaRepository<StaffJoinRequest, UUID> {

    Optional<StaffJoinRequest> findFirstByCustomer_IdAndVenue_IdAndStatus(UUID customerId, UUID venueId,
                                                                          StaffJoinRequestStatus status);

    long countByVenue_IdAndStatus(UUID venueId, StaffJoinRequestStatus status);

    List<StaffJoinRequest> findAllByCustomer_IdOrderByRequestedAtDesc(UUID customerId);

    List<StaffJoinRequest> findAllByCustomer_IdAndStatus(UUID customerId, StaffJoinRequestStatus status);

    // The person's own list: the latest ones only.
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"venue", "customer", "staffUser"})
    List<StaffJoinRequest> findTop20ByCustomer_IdOrderByRequestedAtDesc(UUID customerId);

    // Owner's list, filtered and paged in the database (venue/status optional → four variants;
    // a ":x is null" UUID parameter is unreliable on Postgres).
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"venue", "customer", "staffUser"})
    org.springframework.data.domain.Page<StaffJoinRequest> findByVenue_Tenant_Id(
            UUID tenantId, org.springframework.data.domain.Pageable pageable);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"venue", "customer", "staffUser"})
    org.springframework.data.domain.Page<StaffJoinRequest> findByVenue_Tenant_IdAndVenue_Id(
            UUID tenantId, UUID venueId, org.springframework.data.domain.Pageable pageable);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"venue", "customer", "staffUser"})
    org.springframework.data.domain.Page<StaffJoinRequest> findByVenue_Tenant_IdAndStatus(
            UUID tenantId, StaffJoinRequestStatus status, org.springframework.data.domain.Pageable pageable);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"venue", "customer", "staffUser"})
    org.springframework.data.domain.Page<StaffJoinRequest> findByVenue_Tenant_IdAndVenue_IdAndStatus(
            UUID tenantId, UUID venueId, StaffJoinRequestStatus status, org.springframework.data.domain.Pageable pageable);

    @Query("select r.customer.id from StaffJoinRequest r where r.id = :id")
    Optional<UUID> findCustomerIdById(@Param("id") UUID id);

    // Approve/reject/cancel lock the request so two owners (or owner + the person cancelling)
    // can't decide it twice.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from StaffJoinRequest r where r.id = :id")
    Optional<StaffJoinRequest> findByIdForUpdate(@Param("id") UUID id);
}
