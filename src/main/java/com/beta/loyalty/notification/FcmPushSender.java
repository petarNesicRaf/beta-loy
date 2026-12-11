package com.beta.loyalty.notification;

import com.google.firebase.messaging.AndroidConfig;
import com.google.firebase.messaging.AndroidNotification;
import com.google.firebase.messaging.ApnsConfig;
import com.google.firebase.messaging.Aps;
import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.MulticastMessage;
import com.google.firebase.messaging.Notification;
import com.google.firebase.messaging.SendResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Sends through Firebase Cloud Messaging: Android directly, iOS through APNs (the APNs key is set up
 * in the Firebase project, not here).
 */
public class FcmPushSender implements PushSender {

    private static final Logger log = LoggerFactory.getLogger(FcmPushSender.class);

    // FCM's answer for a token that will never work again. Not INVALID_ARGUMENT: FCM also returns
    // it when the *message* is bad (e.g. too large), and then every recipient's token would be
    // dropped. A genuinely malformed token is left to the stale-token cleanup instead.
    private static final Set<MessagingErrorCode> DEAD_TOKEN = Set.of(
            MessagingErrorCode.UNREGISTERED, MessagingErrorCode.SENDER_ID_MISMATCH);
    private static final int MAX_TOKENS_PER_CALL = 500; // FCM multicast limit

    private final FirebaseMessaging messaging;
    private final String androidChannelId;

    public FcmPushSender(FirebaseMessaging messaging, String androidChannelId) {
        this.messaging = messaging;
        this.androidChannelId = androidChannelId;
    }

    @Override
    public List<String> send(List<String> tokens, PushMessage message) {
        List<String> dead = new ArrayList<>();
        for (int from = 0; from < tokens.size(); from += MAX_TOKENS_PER_CALL) {
            List<String> chunk = tokens.subList(from, Math.min(tokens.size(), from + MAX_TOKENS_PER_CALL));
            MulticastMessage multicast = MulticastMessage.builder()
                    .addAllTokens(chunk)
                    .setNotification(Notification.builder().setTitle(message.title()).setBody(message.body()).build())
                    .putAllData(message.fullData())
                    .setAndroidConfig(AndroidConfig.builder()
                            .setPriority(AndroidConfig.Priority.HIGH)
                            .setNotification(AndroidNotification.builder().setChannelId(androidChannelId).build())
                            .build())
                    .setApnsConfig(ApnsConfig.builder()
                            .setAps(Aps.builder().setSound("default").build())
                            .build())
                    .build();
            try {
                BatchResponse response = messaging.sendEachForMulticast(multicast);
                List<SendResponse> results = response.getResponses();
                for (int i = 0; i < results.size(); i++) {
                    SendResponse r = results.get(i);
                    if (r.isSuccessful()) continue;
                    FirebaseMessagingException e = r.getException();
                    if (e != null && DEAD_TOKEN.contains(e.getMessagingErrorCode())) {
                        dead.add(chunk.get(i));
                    } else {
                        log.warn("Push {} failed for one device: {}", message.type(), e == null ? "?" : e.getMessage());
                    }
                }
            } catch (FirebaseMessagingException e) {
                log.warn("Push {} to {} device(s) failed: {}", message.type(), chunk.size(), e.getMessage());
            }
        }
        return dead;
    }
}
