package com.beta.loyalty.domain;

import com.beta.loyalty.domain.BaseEntity;
import com.beta.loyalty.domain.enums.CustomerStatus;
import com.beta.loyalty.domain.PointsAccount;
import com.beta.loyalty.domain.ReceiptClaim;
import com.beta.loyalty.domain.RedemptionRequest;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;
@Getter
@Setter
@Entity
@Table(name = "customers",
        indexes = {
                @Index(name = "ix_customers_username", columnList = "username"),
                @Index(name = "ix_customers_display_name", columnList = "displayName")
        },
        uniqueConstraints = {
                @UniqueConstraint(name = "ux_customers_username", columnNames = {"username"}),
                // Phone is a login identifier; the many NULLs (customers without a phone) are
                // treated as distinct by Postgres, so only real numbers must be unique.
                @UniqueConstraint(name = "ux_customers_phone", columnNames = {"phone"})
        })
public class Customer extends BaseEntity {
    @Column(length = 320)
    String email;

    @Column(nullable = false, length = 32)
    String username;

    @Column(length = 40)
    String phone;

    @Column(length = 120)
    String displayName;

    @Column(length = 255)
    String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    CustomerStatus status = CustomerStatus.ACTIVE;

    @OneToMany(mappedBy = "customer", fetch = FetchType.LAZY)
    List<PointsAccount> pointsAccounts = new ArrayList<>();

    @OneToMany(mappedBy = "initiatorCustomer", fetch = FetchType.LAZY)
    List<ReceiptClaim> initiatedClaims = new ArrayList<>();

    @OneToMany(mappedBy = "customer", fetch = FetchType.LAZY)
    List<RedemptionRequest> redemptionRequests = new ArrayList<>();
//
//    @PrePersist @PreUpdate
//    void normUsername() {
//        if (username != null) username = username.toLowerCase().trim();
//    }
}
