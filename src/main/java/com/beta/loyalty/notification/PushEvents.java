package com.beta.loyalty.notification;

import java.util.UUID;

/**
 * Things that happened and deserve a notification. Published inside the business transaction with
 * plain values only (no entities: the listener runs later on another thread), delivered by
 * PushEventListener only after that transaction committed.
 */
public final class PushEvents {

    private PushEvents() {}

    public record RedemptionDecided(UUID customerId, UUID redemptionId, UUID venueId, String venueName,
                                    String rewardName, boolean approved, String reason) {}

    public record SplitReceived(UUID recipientId, UUID allocationId, UUID claimId, String fromName,
                                String venueName, long points) {}

    public record FriendRequestReceived(UUID recipientId, UUID senderId, UUID friendshipId, String fromName) {}

    public record FriendRequestAccepted(UUID recipientId, UUID friendshipId, String byName) {}

    public record StaffJoinDecided(UUID customerId, UUID requestId, UUID venueId, String venueName,
                                   UUID staffUserId, boolean approved) {}

    public record StaffJoinRequested(UUID tenantId, UUID requestId, UUID venueId, String venueName,
                                     String personName) {}
}
