package com.beta.loyalty.repository.venue;

import com.beta.loyalty.domain.VenueStaffAssignment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VenueStaffAssignmentRepository extends JpaRepository<VenueStaffAssignment, UUID> {
    boolean existsByStaffUserIdAndVenueIdAndActiveTrue(UUID staffUserId, UUID venueId);

    /**
     * May this staff account act at this venue? Staff: an active assignment. Owner: any venue of
     * their own business - owners are tenant-wide (their token has no venue) and are usually not
     * assigned to venues they open later. The owner part reads the current request's principal, so
     * it only applies when staffUserId is the caller.
     */
    default boolean isAssignedOrOwner(UUID staffUserId, UUID venueId) {
        if (existsByStaffUserIdAndVenueIdAndActiveTrue(staffUserId, venueId)) return true;
        var p = com.beta.loyalty.security.CurrentUser.principal().orElse(null);
        return p != null && p.userId().equals(staffUserId) && p.tenantId() != null
                && com.beta.loyalty.security.CurrentUser.hasRole("OWNER")
                && existsVenueInTenant(venueId, p.tenantId());
    }

    @org.springframework.data.jpa.repository.Query(
            "select count(v) > 0 from Venue v where v.id = :venueId and v.tenant.id = :tenantId")
    boolean existsVenueInTenant(@org.springframework.data.repository.query.Param("venueId") UUID venueId,
                                @org.springframework.data.repository.query.Param("tenantId") UUID tenantId);
    List<VenueStaffAssignment> findAllByVenueId(UUID venueId);
    List<VenueStaffAssignment> findAllByStaffUserIdAndActiveTrue(UUID staffUserId);
    Optional<VenueStaffAssignment> findByVenueIdAndStaffUserId(UUID venueId, UUID staffUserId);
}
