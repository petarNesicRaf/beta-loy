package com.beta.loyalty.notification;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * app.push.*: enabled turns on real sending through FCM; credentialsPath points to the Firebase
 * service account JSON (never in the repo; one per environment). androidChannelId must match the
 * notification channel the Android app creates. Tokens not seen for staleTokenDays are dropped.
 */
@ConfigurationProperties(prefix = "app.push")
public record PushProperties(
        boolean enabled,
        String credentialsPath,
        String androidChannelId,
        Integer staleTokenDays,
        Integer maxDevicesPerPerson
) {
    public String channel() { return androidChannelId == null || androidChannelId.isBlank() ? "default" : androidChannelId; }
    public int staleDays() { return staleTokenDays == null ? 60 : staleTokenDays; }
    public int maxDevices() { return maxDevicesPerPerson == null ? 10 : maxDevicesPerPerson; }
}
