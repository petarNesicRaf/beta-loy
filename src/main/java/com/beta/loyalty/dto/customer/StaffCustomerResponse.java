package com.beta.loyalty.dto.customer;

import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.enums.CustomerStatus;

import java.util.UUID;

// Deliberately no email/phone: staff look a customer up by username to accept a reward, they have
// no need for the customer's contact details (and exposing them platform-wide was a privacy leak).
public record StaffCustomerResponse(
        UUID id,
        String username,
        String displayName,
        CustomerStatus status
) {
    public static StaffCustomerResponse from(Customer c) {
        return new StaffCustomerResponse(
                c.getId(),
                c.getUsername(),
                c.getDisplayName(),
                c.getStatus()
        );
    }
}
