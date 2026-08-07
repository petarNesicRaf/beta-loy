package com.beta.loyalty.dto.analytics;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record RewardsAnalyticsResponse(
        UUID venueId,
        LocalDate from,
        LocalDate to,
        List<TopReward> topRewards,
        double approvalRate,   // 0..1, share of DECIDED requests that were approved
        double declineRate,    // 0..1, share of DECIDED requests that were rejected
        Double avgDecisionMinutes // null when there were no decisions in range
) {
    public record TopReward(UUID rewardId, String name, long redemptionCount, long pointsSpent) {}
}
