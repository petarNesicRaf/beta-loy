package com.beta.loyalty.dto.staff;

import com.beta.loyalty.domain.Role;
import com.beta.loyalty.domain.StaffUser;
import com.beta.loyalty.domain.enums.StaffStatus;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public record StaffMemberResponse(
        UUID id,
        String email,
        StaffStatus status,
        Set<String> roles,
        List<UUID> venueIds,
        OffsetDateTime lastLoginAt
) {
    public static StaffMemberResponse from(StaffUser u, List<UUID> venueIds) {
        return new StaffMemberResponse(
                u.getId(),
                u.getEmail(),
                u.getStatus(),
                u.getRoles().stream().map(Role::getName).collect(Collectors.toSet()),
                venueIds,
                u.getLastLoginAt()
        );
    }
}
