package com.beta.loyalty.domain;

import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.enums.RedemptionStatus;
import com.beta.loyalty.domain.Reward;
import com.beta.loyalty.domain.TenantOwnedEntity;
import com.beta.loyalty.domain.Venue;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
@Getter
@Setter
@Entity
@Table(
        name = "redemption_requests",
        uniqueConstraints = {
                @UniqueConstraint(name = "ux_redemption_customer_idem",
                        columnNames = {"customer_id", "idempotency_key"})
        },
        indexes = {
                @Index(name = "ix_redemption_venue_status",
                        columnList = "venue_id,status"),
                // Staff looks a request up by the short code within their venue.
                @Index(name = "ix_redemption_venue_code",
                        columnList = "venue_id,code")
        }
)
public class RedemptionRequest extends TenantOwnedEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "venue_id", nullable = false)
    Venue venue;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false)
    Customer customer;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reward_id", nullable = false)
    Reward reward;

    @Column(nullable = false)
    long pointsCostSnapshot;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    RedemptionStatus status = RedemptionStatus.PENDING;

    @Column(nullable = false, columnDefinition = "timestamptz")
    OffsetDateTime requestedAt = OffsetDateTime.now();

    @Column(nullable = false, columnDefinition = "timestamptz")
    OffsetDateTime expiresAt;

    @Column(columnDefinition = "timestamptz")
    OffsetDateTime approvedAt;

    @Column(columnDefinition = "timestamptz")
    OffsetDateTime rejectedAt;

    @Column(columnDefinition = "timestamptz")
    OffsetDateTime fulfilledAt;

    @Column(length = 500)
    String customerNote;

    @Column(name = "idempotency_key", length = 80)
    String idempotencyKey;

    // Short 6-digit code the customer shows the staff (also encoded in the QR). Unique among the
    // ACTIVE (PENDING, not expired) requests of a venue; old rows keep their code for the record.
    @Column(length = 6)
    String code;

    @Version
    long version;

    @OneToOne(mappedBy = "redemptionRequest", fetch = FetchType.LAZY,
            cascade = CascadeType.ALL, orphanRemoval = true)
    RedemptionDecision decision;

    /**
     * The status as everyone should see it: a PENDING request whose 5 minutes are up is EXPIRED,
     * even before RedemptionExpiryJob has flipped the stored value.
     */
    public RedemptionStatus effectiveStatus(OffsetDateTime now) {
        if (status == RedemptionStatus.PENDING && expiresAt != null && !now.isBefore(expiresAt)) {
            return RedemptionStatus.EXPIRED;
        }
        return status;
    }
}
