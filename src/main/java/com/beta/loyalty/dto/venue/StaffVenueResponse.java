package com.beta.loyalty.dto.venue;

import com.beta.loyalty.domain.Venue;
import com.beta.loyalty.domain.enums.GeoSource;
import com.beta.loyalty.domain.enums.VenueStatus;
import com.beta.loyalty.domain.enums.VenueType;
import com.beta.loyalty.service.storage.ImageUrlResolver;

import java.util.UUID;

public record StaffVenueResponse(
        UUID id,
        UUID tenantId,
        String name,
        String pib,
        String address,
        String city,
        String country,
        String timezone,
        VenueStatus status,
        VenueType type,
        String imageUrl,
        Double latitude,
        Double longitude,
        GeoSource geoSource
) {
    public static StaffVenueResponse from(Venue v) {
        return new StaffVenueResponse(
                v.getId(),
                v.getTenant().getId(),
                v.getName(),
                v.getPib(),
                v.getAddress(),
                v.getCity(),
                v.getCountry(),
                v.getTimezone(),
                v.getStatus(),
                v.getType(),
                ImageUrlResolver.resolve(v.getImagePath()),
                v.getLatitude(),
                v.getLongitude(),
                v.getGeoSource()
        );
    }
}