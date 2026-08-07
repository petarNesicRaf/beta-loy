package com.beta.loyalty.dto.venue;

import com.beta.loyalty.domain.enums.VenueType;
import com.beta.loyalty.domain.Venue;

import java.util.UUID;

public record VenueDetailsResponse (
        UUID id,
        String name,
        String address,
        String city,
        String country,
        String timezone,
        String type,
        Double latitude,
        Double longitude
){
    public static VenueDetailsResponse from(Venue v) {
        return new VenueDetailsResponse(
                v.getId(), v.getName(), v.getAddress(), v.getCity(), v.getCountry(), v.getTimezone(), String.valueOf(v.getType()),
                v.getLatitude(), v.getLongitude()
        );
    }
}