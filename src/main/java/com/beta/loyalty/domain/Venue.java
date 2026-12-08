package com.beta.loyalty.domain;

import com.beta.loyalty.domain.BaseEntity;
import com.beta.loyalty.domain.enums.GeoSource;
import com.beta.loyalty.domain.enums.VenueStatus;
import com.beta.loyalty.domain.enums.VenueType;
import com.beta.loyalty.domain.PointsRule;
import com.beta.loyalty.domain.Receipt;
import com.beta.loyalty.domain.Reward;
import com.beta.loyalty.domain.VenueStaffAssignment;
import com.beta.loyalty.domain.Tenant;
import com.beta.loyalty.domain.TenantOwnedEntity;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;
@Getter
@Setter
@Entity
@org.hibernate.annotations.DynamicUpdate // a venue edit loaded earlier must not write back an old join_code
@Table(name = "venues")
public class Venue extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tenant_id", nullable = false)
    Tenant tenant;

    @Column(nullable = false, length = 200)
    String name;

    @Column(length = 30)
    String pib; // optional: venue-level PIB

    @Column(length = 400)
    String address;

    @Column(length = 120)
    String city;

    @Column(length = 80)
    String country;

    @Column(length = 80)
    String timezone;

    // Null until geocoding succeeds (or an explicit pin is set) - address alone isn't enough for map/distance features.
    Double latitude;

    Double longitude;

    // Whether latitude/longitude came from auto-geocoding the address or were set explicitly (e.g. a dragged pin).
    // Prevents address-only edits from silently clobbering a manually corrected pin.
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    GeoSource geoSource;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    VenueStatus status = VenueStatus.ACTIVE;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    VenueType type = VenueType.DEFAULT;

    @Column(length = 255)
    String imagePath;

    // Code the owner tells their staff ("Radim u lokalu"): staff send it with a join request that the
    // owner then approves. Knowing it grants nothing by itself. Null until first shown to the owner.
    @Column(name = "join_code", length = 20, unique = true)
    String joinCode;

    @OneToMany(mappedBy = "venue", fetch = FetchType.LAZY)
    List<VenueStaffAssignment> staffAssignments = new ArrayList<>();

    @OneToMany(mappedBy = "venue", fetch = FetchType.LAZY)
    List<Reward> rewards = new ArrayList<>();

    @OneToMany(mappedBy = "venue", fetch = FetchType.LAZY)
    List<Receipt> receipts = new ArrayList<>();

    @OneToMany(mappedBy = "venue", fetch = FetchType.LAZY)
    List<PointsRule> pointsRules = new ArrayList<>();
}
