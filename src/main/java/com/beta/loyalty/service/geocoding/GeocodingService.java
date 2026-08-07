package com.beta.loyalty.service.geocoding;

import java.util.Optional;

public interface GeocodingService {

    /**
     * Resolves a venue address to coordinates. Never throws - returns
     * Optional.empty() if geocoding is disabled/unconfigured, the address
     * couldn't be resolved, or the request failed for any reason.
     */
    Optional<GeoPoint> geocode(String address, String city, String country);
}