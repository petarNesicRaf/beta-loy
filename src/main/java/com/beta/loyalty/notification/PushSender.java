package com.beta.loyalty.notification;

import java.util.List;

/** Delivers one message to some device tokens. FCM in real environments, a log line otherwise. */
public interface PushSender {

    /** @return the tokens FCM says are dead (app uninstalled, token rotated) - to be deleted */
    List<String> send(List<String> tokens, PushMessage message);
}
