package com.beta.loyalty.domain;

import com.beta.loyalty.domain.BaseEntity;
import com.beta.loyalty.domain.enums.StaffStatus;
import com.beta.loyalty.domain.Tenant;
import com.beta.loyalty.domain.TenantOwnedEntity;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
@Getter
@Setter
@Entity
@Table(name = "staff_users",
        uniqueConstraints = @UniqueConstraint(name = "ux_staff_tenant_customer",
                columnNames = {"tenant_id", "customer_id"}))
public class StaffUser extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tenant_id", nullable = false)
    Tenant tenant;

    // Password accounts (owners, older staff) log in with this. Staff who joined with Google/Apple
    // through a join request have no email/password here: they are the linked customer below.
    @Column(length = 320)
    String email;

    // The person behind a staff profile that was created from an approved join request: they sign
    // in with Google/Apple as this customer and switch to the staff role. One profile per tenant.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id")
    Customer customer;

    // Only for password accounts. For a linked profile the name is read from the person
    // (nameToShow), so renaming or deleting the customer account is reflected right away.
    @Column(length = 120)
    String displayName;

    /** Name to show for this profile; null once the linked person deleted their account. */
    public String nameToShow() {
        if (customer == null) return displayName;
        if (customer.getStatus() == com.beta.loyalty.domain.enums.CustomerStatus.DISABLED) return null;
        return customer.getDisplayName() != null ? customer.getDisplayName() : customer.getUsername();
    }

    /** Email to show: the account's own, or the linked person's. */
    public String emailToShow() {
        if (email != null || customer == null) return email;
        return customer.getStatus() == com.beta.loyalty.domain.enums.CustomerStatus.DISABLED ? null : customer.getEmail();
    }

    @Column(length = 255)
    String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    StaffStatus status = StaffStatus.ACTIVE;

    @Column(columnDefinition = "timestamptz")
    OffsetDateTime lastLoginAt;



    @OneToMany(mappedBy = "staffUser", fetch = FetchType.LAZY)
    List<VenueStaffAssignment> venueAssignments = new ArrayList<>();



    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "staff_user_roles",
            joinColumns = @JoinColumn(name = "staff_user_id"),
            inverseJoinColumns = @JoinColumn(name = "role_id")
    )
    Set<Role> roles = new HashSet<>();
}
