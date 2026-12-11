package com.beta.loyalty.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/** Used when app.push.enabled=false (local dev, tests): nothing leaves the server. */
public class LoggingPushSender implements PushSender {

    private static final Logger log = LoggerFactory.getLogger(LoggingPushSender.class);

    @Override
    public List<String> send(List<String> tokens, PushMessage message) {
        log.info("[PUSH disabled] {} to {} device(s): \"{}\" - \"{}\" data={}",
                message.type(), tokens.size(), message.title(), message.body(), message.fullData());
        return List.of();
    }
}
