package com.beta.loyalty.repository.tenant;

import com.beta.loyalty.domain.Tenant;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface TenantRepository extends JpaRepository<Tenant, UUID> {
    Optional<Tenant> findByNameIgnoreCase(String name);

    // Serializes changes to who the tenant's owners are (two owners demoting each other at once).
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select t from Tenant t where t.id = :id")
    Optional<Tenant> findByIdForUpdate(@org.springframework.data.repository.query.Param("id") UUID id);
}
