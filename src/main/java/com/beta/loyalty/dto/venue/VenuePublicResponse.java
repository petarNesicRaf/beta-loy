package com.beta.loyalty.dto.venue;

import com.beta.loyalty.domain.enums.VenueType;
import com.beta.loyalty.domain.Venue;
import com.beta.loyalty.service.storage.ImageUrlResolver;

import java.util.UUID;

public record VenuePublicResponse(
        UUID id,
        String name,
        String address,
        String city,
        String country,
        String type,
        String imageUrl,
        Double latitude,
        Double longitude
) {
    public static VenuePublicResponse from(Venue v){
        return new VenuePublicResponse(
                v.getId(),
                v.getName(),
                v.getAddress(),
                v.getCity(),
                v.getCountry(),
                String.valueOf(v.getType()),
                ImageUrlResolver.resolve(v.getImagePath()),
                v.getLatitude(),
                v.getLongitude()
        );
    }
}