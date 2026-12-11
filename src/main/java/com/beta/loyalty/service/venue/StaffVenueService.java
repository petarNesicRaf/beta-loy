package com.beta.loyalty.service.venue;

import com.beta.loyalty.domain.Venue;
import com.beta.loyalty.domain.enums.GeoSource;
import com.beta.loyalty.domain.enums.VenueType;
import com.beta.loyalty.dto.venue.StaffVenueResponse;
import com.beta.loyalty.dto.venue.UpdateVenueRequest;
import com.beta.loyalty.dto.venue.UpdateVenueStatusRequest;
import com.beta.loyalty.dto.venue.VenueCreateRequest;
import com.beta.loyalty.exception.ForbiddenException;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.repository.tenant.TenantRepository;
import com.beta.loyalty.repository.venue.VenueRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import com.beta.loyalty.security.CurrentUser;
import com.beta.loyalty.service.geocoding.GeoPoint;
import com.beta.loyalty.service.geocoding.GeocodingService;
import com.beta.loyalty.service.storage.ImageStorageService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class StaffVenueService {
    private final VenueRepository venueRepository;
    private final VenueStaffAssignmentRepository staffAssignmentRepository;
    private final TenantRepository tenantRepository;
    private final ImageStorageService imageStorageService;
    private final GeocodingService geocodingService;

    @CacheEvict(value = "venues", allEntries = true)
    @Transactional
    public StaffVenueResponse createVenue(UUID tenantId, VenueCreateRequest req) {
        Venue venue = new Venue();
        venue.setTenant(tenantRepository.getReferenceById(tenantId));
        venue.setName(req.name());
        venue.setPib(req.pib());
        venue.setAddress(req.address());
        venue.setCity(req.city());
        venue.setCountry(req.country());
        venue.setTimezone(req.timezone());
        venue.setType(req.type() != null ? req.type() : VenueType.DEFAULT);

        if (req.latitude() != null && req.longitude() != null) {
            venue.setLatitude(req.latitude());
            venue.setLongitude(req.longitude());
            venue.setGeoSource(GeoSource.MANUAL);
        } else {
            geocodingService.geocode(req.address(), req.city(), req.country()).ifPresent(point -> {
                venue.setLatitude(point.latitude());
                venue.setLongitude(point.longitude());
                venue.setGeoSource(GeoSource.AUTO);
            });
        }

        return StaffVenueResponse.from(venueRepository.save(venue));
    }

    @Transactional(readOnly = true)
    public Page<StaffVenueResponse> listVenues(UUID tenantId, Pageable pageable) {
        return venueRepository.findAllByTenantId(tenantId, pageable)
                .map(StaffVenueResponse::from);
    }

    @Transactional(readOnly = true)
    public StaffVenueResponse getVenue(UUID tenantId, UUID id) {
        return StaffVenueResponse.from(findForTenant(tenantId, id));
    }

    @CacheEvict(value = "venues", allEntries = true)
    @Transactional
    public StaffVenueResponse updateVenue(UUID staffUserId, UUID tenantId, UUID id, UpdateVenueRequest req) {
        Venue venue = findForTenant(tenantId, id);
        requireVenueAssignment(staffUserId, id);

        boolean addressChanged = req.address() != null || req.city() != null || req.country() != null;

        if (req.name() != null) venue.setName(req.name());
        if (req.pib() != null) venue.setPib(req.pib());
        if (req.address() != null) venue.setAddress(req.address());
        if (req.city() != null) venue.setCity(req.city());
        if (req.country() != null) venue.setCountry(req.country());
        if (req.timezone() != null) venue.setTimezone(req.timezone());
        if (req.type() != null) venue.setType(req.type());

        if (req.latitude() != null && req.longitude() != null) {
            // Explicit pin (e.g. dragged on a map) always wins and is remembered as manual.
            venue.setLatitude(req.latitude());
            venue.setLongitude(req.longitude());
            venue.setGeoSource(GeoSource.MANUAL);
        } else if (addressChanged && venue.getGeoSource() != GeoSource.MANUAL) {
            // Address text changed and nobody has manually pinned this venue - re-geocode.
            // A failed lookup leaves the previous coordinates untouched rather than wiping them.
            geocodingService.geocode(venue.getAddress(), venue.getCity(), venue.getCountry()).ifPresent(point -> {
                venue.setLatitude(point.latitude());
                venue.setLongitude(point.longitude());
                venue.setGeoSource(GeoSource.AUTO);
            });
        }

        return StaffVenueResponse.from(venue);
    }

    // Forces a fresh geocode from the venue's current address, overriding any manual pin.
    // Useful when the owner wants to reset a bad manual pin, or an earlier auto-geocode failed.
    @CacheEvict(value = "venues", allEntries = true)
    @Transactional
    public StaffVenueResponse regeocodeVenue(UUID staffUserId, UUID tenantId, UUID id) {
        Venue venue = findForTenant(tenantId, id);
        requireVenueAssignment(staffUserId, id);

        GeoPoint point = geocodingService.geocode(venue.getAddress(), venue.getCity(), venue.getCountry())
                .orElseThrow(() -> new IllegalArgumentException("Could not resolve coordinates for this venue's address"));
        venue.setLatitude(point.latitude());
        venue.setLongitude(point.longitude());
        venue.setGeoSource(GeoSource.AUTO);

        return StaffVenueResponse.from(venue);
    }

    // Also the rewards cache: customers' reward lists only show ACTIVE venues.
    @org.springframework.cache.annotation.Caching(evict = {
            @CacheEvict(value = "venues", allEntries = true),
            @CacheEvict(value = "venue-rewards", allEntries = true)})
    @Transactional
    public StaffVenueResponse updateVenueStatus(UUID staffUserId, UUID tenantId, UUID id, UpdateVenueStatusRequest req) {
        Venue venue = findForTenant(tenantId, id);
        requireVenueAssignment(staffUserId, id);

        venue.setStatus(req.status());
        return StaffVenueResponse.from(venue);
    }

    @CacheEvict(value = "venues", allEntries = true)
    @Transactional
    public StaffVenueResponse uploadImage(UUID staffUserId, UUID tenantId, UUID id, MultipartFile file) {
        Venue venue = findForImageEdit(staffUserId, tenantId, id);

        String oldPath = venue.getImagePath();
        venue.setImagePath(imageStorageService.upload(file, "venues/" + id));
        if (oldPath != null) {
            imageStorageService.delete(oldPath);
        }

        return StaffVenueResponse.from(venue);
    }

    @CacheEvict(value = "venues", allEntries = true)
    @Transactional
    public StaffVenueResponse removeImage(UUID staffUserId, UUID tenantId, UUID id) {
        Venue venue = findForImageEdit(staffUserId, tenantId, id);

        if (venue.getImagePath() != null) {
            imageStorageService.delete(venue.getImagePath());
            venue.setImagePath(null);
        }

        return StaffVenueResponse.from(venue);
    }

    private Venue findForTenant(UUID tenantId, UUID id) {
        return venueRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new NotFoundException("Venue not found"));
    }

    // platform admins can manage images for any venue, regardless of tenant/assignment
    private Venue findForImageEdit(UUID staffUserId, UUID tenantId, UUID id) {
        if (CurrentUser.isPlatformAdmin()) {
            return venueRepository.findById(id)
                    .orElseThrow(() -> new NotFoundException("Venue not found"));
        }

        Venue venue = findForTenant(tenantId, id);
        requireVenueAssignment(staffUserId, id);
        return venue;
    }

    private void requireVenueAssignment(UUID staffUserId, UUID venueId) {
        if (!staffAssignmentRepository.isAssignedOrOwner(staffUserId, venueId)) {
            throw new ForbiddenException("Staff not assigned to this venue");
        }
    }

}
