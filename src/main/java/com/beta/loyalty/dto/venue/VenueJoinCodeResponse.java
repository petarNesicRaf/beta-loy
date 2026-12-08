package com.beta.loyalty.dto.venue;

import java.util.UUID;

/** The code the owner tells staff so they can ask to work at this venue. */
public record VenueJoinCodeResponse(
        UUID venueId,
        String venueName,
        String joinCode
) {
}
