package com.beta.loyalty.domain;

import com.beta.loyalty.domain.enums.DevicePlatform;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * One installation of the app that can receive push notifications (an FCM registration token).
 * It belongs to a person: the customer account (also for staff who joined with Google/Apple - they
 * are that customer), or, for password-only staff/owner accounts, the staff profile. Exactly one of
 * the two is set. When another person signs in on the same phone, the row moves to them.
 */
@Getter
@Setter
@Entity
@Table(name = "device_tokens",
        uniqueConstraints = @UniqueConstraint(name = "ux_device_token", columnNames = "token"),
        indexes = {
                @Index(name = "ix_device_token_customer", columnList = "customer_id"),
                @Index(name = "ix_device_token_staff", columnList = "staff_user_id")
        })
public class DeviceToken extends BaseEntity {

    @Column(nullable = false, length = 512)
    String token;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    DevicePlatform platform;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id")
    Customer customer;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "staff_user_id")
    StaffUser staffUser;

    @Column(nullable = false, columnDefinition = "timestamptz")
    OffsetDateTime lastSeenAt;
}
