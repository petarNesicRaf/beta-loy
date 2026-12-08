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

    // Owner's list: every request for the tenant's venues, newest first (filtered in the service;
    // a tenant has few of these).
    List<StaffJoinRequest> findAllByVenue_Tenant_IdOrderByRequestedAtDesc(UUID tenantId);

    // Approve/reject/cancel lock the request so two owners (or owner + the person cancelling)
    // can't decide it twice.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from StaffJoinRequest r where r.id = :id")
    Optional<StaffJoinRequest> findByIdForUpdate(@Param("id") UUID id);
}
