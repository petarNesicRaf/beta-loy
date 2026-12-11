package com.beta.loyalty.notification;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One notification. title/body are shown by the phone; data goes to the app: always "type" and
 * "role" (which role of the person it is for: CUSTOMER or STAFF, so a person who is both can be
 * switched to the right one), plus ids for the screen to open. Data values must be strings (FCM).
 */
public record PushMessage(PushType type, String role, String title, String body, Map<String, String> data) {

    public static PushMessage forCustomer(PushType type, String title, String body, Map<String, String> data) {
        return new PushMessage(type, "CUSTOMER", title, body, data);
    }

    public static PushMessage forStaff(PushType type, String title, String body, Map<String, String> data) {
        return new PushMessage(type, "STAFF", title, body, data);
    }

    /** Everything the app receives as data, "type" and "role" included. */
    public Map<String, String> fullData() {
        Map<String, String> all = new LinkedHashMap<>();
        if (data != null) data.forEach((k, v) -> { if (v != null) all.put(k, v); });
        all.put("type", type.name());
        all.put("role", role);
        return all;
    }
}
