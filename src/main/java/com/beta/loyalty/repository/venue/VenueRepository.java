package com.beta.loyalty.repository.venue;

import com.beta.loyalty.domain.enums.VenueStatus;
import com.beta.loyalty.domain.enums.VenueType;
import com.beta.loyalty.domain.Tenant;
import com.beta.loyalty.domain.Venue;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VenueRepository extends JpaRepository<Venue, UUID> {
    Optional<Venue> findByTenantAndNameIgnoreCase(Tenant tenant, String name);
    Page<Venue> findAllByStatus(VenueStatus status, Pageable pageable);
    Optional<Venue> findByIdAndStatus(UUID id, VenueStatus status);
    boolean existsByIdAndStatus(UUID id, VenueStatus status);
    Optional<Venue> findByIdAndTenantId(UUID id, UUID tenantId);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from Venue v where v.id = :id")
    Optional<Venue> findByIdForUpdate(@Param("id") UUID id);

    // Join code create/regenerate: one writer at a time, so two screens can't show different codes.
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from Venue v where v.id = :id and v.tenant.id = :tenantId")
    Optional<Venue> findByIdAndTenantIdForUpdate(@Param("id") UUID id, @Param("tenantId") UUID tenantId);

    Optional<Venue> findByJoinCode(String joinCode);

    boolean existsByJoinCode(String joinCode);
    Page<Venue> findAllByTenantId(UUID tenantId, Pageable pageable);

    @Query("""
        select v from Venue v
        where v.status = 'ACTIVE'
          and lower(v.name) like :namePattern escape '\\'
          and v.type in :types
        order by v.name
    """)
    Page<Venue> search(
            @Param("namePattern") String namePattern,
            @Param("types") Collection<VenueType> types,
            Pageable pageable
    );

    // Active venues whose PIB equals the given (already digits-only) value. A PIB belongs to a
    // company, so a chain returns several venues; the receipt-claim flow treats that as ambiguous
    // and asks the client for a venueId. Stored PIB is stripped of any non-digits for the compare.
    @Query(value = """
        select * from venues v
        where v.status = 'ACTIVE'
          and regexp_replace(coalesce(v.pib, ''), '\\D', '', 'g') = :pib
    """, nativeQuery = true)
    List<Venue> findActiveByNormalizedPib(@Param("pib") String pib);
}
