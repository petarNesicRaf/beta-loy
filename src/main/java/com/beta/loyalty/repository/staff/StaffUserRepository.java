package com.beta.loyalty.repository.staff;

import com.beta.loyalty.domain.StaffUser;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface StaffUserRepository extends JpaRepository<StaffUser, UUID> {
    Optional<StaffUser> findByEmail(String email);
    boolean existsByEmail(String email);

    // Owners to notify about something in their business (e.g. a new staff join request).
    @org.springframework.data.jpa.repository.Query("""
        select distinct s.id from StaffUser s join s.roles r
        where s.tenant.id = :tenantId and s.status = com.beta.loyalty.domain.enums.StaffStatus.ACTIVE
          and r.name = 'OWNER'
    """)
    java.util.List<UUID> findActiveOwnerIds(@org.springframework.data.repository.query.Param("tenantId") UUID tenantId);

    // Staff log in by email across all tenants (findByEmailIgnoreCase), so an email may belong to
    // one staff account in the whole system, compared without case.
    boolean existsByEmailIgnoreCase(String email);
    Page<StaffUser> findAllByTenantId(UUID tenantId, Pageable pageable);
    Optional<StaffUser> findByIdAndTenantId(UUID id, UUID tenantId);
    boolean existsByEmailAndTenantId(String email, UUID tenantId);

    // Staff profiles of a person who signs in with Google/Apple (one per tenant at most).
    java.util.List<StaffUser> findAllByCustomer_Id(UUID customerId);

    Optional<StaffUser> findByTenant_IdAndCustomer_Id(UUID tenantId, UUID customerId);
}
