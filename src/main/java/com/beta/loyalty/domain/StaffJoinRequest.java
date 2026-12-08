package com.beta.loyalty.domain;

import com.beta.loyalty.domain.enums.StaffJoinRequestStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * A person (signed in with Google/Apple as a customer) asking to work at a venue. They send the
 * venue's join code; the owner approves (a STAFF profile linked to this customer is created) or
 * rejects. Kept after the decision as a record of who let whom in.
 */
@Getter
@Setter
@Entity
@Table(name = "staff_join_requests",
        indexes = {
                @Index(name = "ix_join_request_venue_status", columnList = "venue_id,status"),
                @Index(name = "ix_join_request_customer", columnList = "customer_id")
        })
public class StaffJoinRequest extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "venue_id", nullable = false)
    Venue venue;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false)
    Customer customer;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    StaffJoinRequestStatus status = StaffJoinRequestStatus.PENDING;

    @Column(nullable = false, columnDefinition = "timestamptz")
    OffsetDateTime requestedAt = OffsetDateTime.now();

    // The owner who approved/rejected it.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "decided_by_staff_id")
    StaffUser decidedBy;

    @Column(columnDefinition = "timestamptz")
    OffsetDateTime decidedAt;

    // The staff profile the approval created (or reactivated).
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "staff_user_id")
    StaffUser staffUser;
}
