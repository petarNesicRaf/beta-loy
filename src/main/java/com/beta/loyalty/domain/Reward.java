package com.beta.loyalty.domain;

import com.beta.loyalty.domain.BaseEntity;
import com.beta.loyalty.domain.enums.RewardStatus;
import com.beta.loyalty.domain.enums.RewardTier;
import com.beta.loyalty.domain.RedemptionRequest;
import com.beta.loyalty.domain.Venue;
import com.beta.loyalty.dto.reward.UpdateRewardRequest;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Getter
@Setter
@Entity
@Table(name = "rewards")
public class Reward extends BaseEntity {
    //promocije koje su vezani za lokal
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "venue_id", nullable = false)
    Venue venue;

    @Column(nullable = false, length = 160)
    String name;

    @Column(length = 1000)
    String description;

    @Column(nullable = false)
    long pointsCost;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    RewardStatus status = RewardStatus.ACTIVE;

    @Column(columnDefinition = "timestamptz")
    OffsetDateTime validFrom;

    @Column(columnDefinition = "timestamptz")
    OffsetDateTime validTo;

    Integer stock;
    Integer perCustomerLimitPerDay;

    @Enumerated(EnumType.STRING)
    @Column(length = 10)
    RewardTier tier;

    @Column(length = 255)
    String imagePath;

    @OneToMany(mappedBy = "reward", fetch = FetchType.LAZY)
    List<RedemptionRequest> redemptionRequests = new ArrayList<>();



    public void update(UpdateRewardRequest request) {

        Optional.ofNullable(request.name())
                .ifPresent(this::setName);

        Optional.ofNullable(request.description())
                .ifPresent(this::setDescription);

        Optional.ofNullable(request.pointsCost())
                .ifPresent(this::setPointsCost);

        Optional.ofNullable(request.validFrom())
                .ifPresent(this::setValidFrom);

        Optional.ofNullable(request.validTo())
                .ifPresent(this::setValidTo);

        Optional.ofNullable(request.stock())
                .ifPresent(this::setStock);

        Optional.ofNullable(request.perCustomerLimitPerDay())
                .ifPresent(this::setPerCustomerLimitPerDay);

        Optional.ofNullable(request.tier())
                .ifPresent(this::setTier);
    }
}
