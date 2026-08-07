package com.beta.loyalty.dto.venue;

import com.beta.loyalty.domain.enums.VenueType;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;

public record UpdateVenueRequest(
        @Size(max = 200) String name,
        @Size(max = 30)  String pib,
        @Size(max = 400) String address,
        @Size(max = 120) String city,
        @Size(max = 80)  String country,
        @Size(max = 80)  String timezone,
        VenueType type,
        // Optional: explicit pin (e.g. owner dragged the marker). Takes priority over re-geocoding
        // and is remembered as "manual" so a later address-only edit won't silently override it.
        @DecimalMin("-90.0") @DecimalMax("90.0") Double latitude,
        @DecimalMin("-180.0") @DecimalMax("180.0") Double longitude
) {
}