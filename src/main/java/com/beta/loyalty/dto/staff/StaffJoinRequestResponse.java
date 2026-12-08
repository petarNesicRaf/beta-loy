package com.beta.loyalty.dto.staff;

import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.StaffJoinRequest;
import com.beta.loyalty.domain.enums.StaffJoinRequestStatus;
import com.beta.loyalty.service.staff.StaffJoinMessages;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * A join request as the person who sent it and the owner who decides it see it. name / username /
 * email come from the person's Google/Apple (customer) account; message is the Serbian status text.
 */
public record StaffJoinRequestResponse(
        UUID id,
        UUID venueId,
        String venueName,
        StaffJoinRequestStatus status,
        String message,
        UUID customerId,
        String name,
        String username,
        String email,
        OffsetDateTime requestedAt,
        OffsetDateTime decidedAt,
        UUID staffUserId
) {
    public static StaffJoinRequestResponse from(StaffJoinRequest r) {
        Customer c = r.getCustomer();
        return new StaffJoinRequestResponse(
                r.getId(),
                r.getVenue().getId(),
                r.getVenue().getName(),
                r.getStatus(),
                StaffJoinMessages.forPerson(r.getStatus()),
                c.getId(),
                c.getDisplayName() != null ? c.getDisplayName() : c.getUsername(),
                c.getUsername(),
                c.getEmail(),
                r.getRequestedAt(),
                r.getDecidedAt(),
                r.getStaffUser() == null ? null : r.getStaffUser().getId()
        );
    }
}
