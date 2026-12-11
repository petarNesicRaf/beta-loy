package com.beta.loyalty.notification;

import java.util.Map;

/** Notification texts (Serbian, latin), one place for all of them. */
final class PushTexts {

    private PushTexts() {}

    static PushMessage redemptionDecided(PushEvents.RedemptionDecided e) {
        Map<String, String> data = Map.of("redemptionId", e.redemptionId().toString(), "venueId", e.venueId().toString());
        if (e.approved()) {
            return PushMessage.forCustomer(PushType.REDEMPTION_APPROVED, "Nagrada je potvrđena",
                    e.rewardName() + " u lokalu " + e.venueName() + ". Uživajte!", data);
        }
        String why = e.reason() == null ? " Poeni vam nisu skinuti." : " " + e.reason();
        return PushMessage.forCustomer(PushType.REDEMPTION_REJECTED, "Zahtev za nagradu je odbijen",
                e.rewardName() + " u lokalu " + e.venueName() + "." + why, data);
    }

    static PushMessage splitReceived(PushEvents.SplitReceived e) {
        return PushMessage.forCustomer(PushType.SPLIT_RECEIVED, "Poeni od prijatelja",
                name(e.fromName()) + " deli račun sa vama: " + e.points() + " poena u lokalu " + e.venueName()
                        + ". Prihvatite ih u aplikaciji.",
                Map.of("allocationId", e.allocationId().toString(), "claimId", e.claimId().toString()));
    }

    static PushMessage friendRequest(PushEvents.FriendRequestReceived e) {
        return PushMessage.forCustomer(PushType.FRIEND_REQUEST, "Novi zahtev za prijateljstvo",
                name(e.fromName()) + " želi da vam bude prijatelj.",
                Map.of("friendshipId", e.friendshipId().toString()));
    }

    static PushMessage friendAccepted(PushEvents.FriendRequestAccepted e) {
        return PushMessage.forCustomer(PushType.FRIEND_ACCEPTED, "Zahtev je prihvaćen",
                name(e.byName()) + " je prihvatio/la vaš zahtev za prijateljstvo.",
                Map.of("friendshipId", e.friendshipId().toString()));
    }

    static PushMessage staffJoinDecided(PushEvents.StaffJoinDecided e) {
        var data = new java.util.HashMap<String, String>();
        data.put("requestId", e.requestId().toString());
        data.put("venueId", e.venueId().toString());
        if (e.approved()) {
            if (e.staffUserId() != null) data.put("staffUserId", e.staffUserId().toString());
            // For the customer side of the person: the app offers "Uđi kao konobar" (switch-role).
            return PushMessage.forCustomer(PushType.STAFF_JOIN_APPROVED, "Primljeni ste u tim",
                    "Vlasnik lokala " + e.venueName() + " je odobrio vaš zahtev. Uđite kao konobar.", data);
        }
        return PushMessage.forCustomer(PushType.STAFF_JOIN_REJECTED, "Zahtev nije odobren",
                "Vlasnik lokala " + e.venueName() + " je odbio vaš zahtev.", data);
    }

    static PushMessage staffJoinRequested(PushEvents.StaffJoinRequested e) {
        return PushMessage.forStaff(PushType.STAFF_JOIN_REQUEST, "Novi konobar čeka odobrenje",
                name(e.personName()) + " želi da radi u lokalu " + e.venueName() + ".",
                Map.of("requestId", e.requestId().toString(), "venueId", e.venueId().toString()));
    }

    static PushMessage test() {
        return PushMessage.forCustomer(PushType.TEST, "Probno obaveštenje",
                "Push obaveštenja rade na ovom telefonu.", Map.of());
    }

    private static String name(String n) {
        return n == null || n.isBlank() ? "Neko" : n;
    }
}
