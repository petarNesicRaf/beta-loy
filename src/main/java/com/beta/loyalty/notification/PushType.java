package com.beta.loyalty.notification;

/** What a push is about; sent as data "type" so the app knows which screen to open. */
public enum PushType {
    REDEMPTION_APPROVED,
    REDEMPTION_REJECTED,
    SPLIT_RECEIVED,
    FRIEND_REQUEST,
    FRIEND_ACCEPTED,
    STAFF_JOIN_APPROVED,
    STAFF_JOIN_REJECTED,
    STAFF_JOIN_REQUEST,   // to owners: someone asks to work at their venue
    TEST
}
