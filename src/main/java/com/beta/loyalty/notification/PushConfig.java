package com.beta.loyalty.notification;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.Executor;

@Configuration
@EnableAsync
@EnableConfigurationProperties(PushProperties.class)
public class PushConfig {

    private static final Logger log = LoggerFactory.getLogger(PushConfig.class);
    private static final String APP_NAME = "loyalty-push";

    /**
     * FCM when app.push.enabled=true (fails startup if the credentials can't be read - a silent
     * "no notifications" in prod is worse); otherwise only log lines.
     */
    @Bean
    public PushSender pushSender(PushProperties props) throws IOException {
        if (!props.enabled()) {
            log.warn("app.push.enabled=false - push notifications are only logged, not sent");
            return new LoggingPushSender();
        }
        if (props.credentialsPath() == null || props.credentialsPath().isBlank()) {
            throw new IllegalStateException("app.push.enabled=true needs app.push.credentials-path "
                    + "(FIREBASE_CREDENTIALS_PATH): the Firebase service account JSON");
        }
        FirebaseApp app;
        try (InputStream in = new FileInputStream(props.credentialsPath())) {
            FirebaseOptions options = FirebaseOptions.builder()
                    .setCredentials(GoogleCredentials.fromStream(in))
                    .build();
            app = FirebaseApp.getApps().stream().filter(a -> a.getName().equals(APP_NAME)).findFirst()
                    .orElseGet(() -> FirebaseApp.initializeApp(options, APP_NAME));
        }
        log.info("Push notifications enabled (FCM)");
        return new FcmPushSender(FirebaseMessaging.getInstance(app), props.channel());
    }

    /**
     * Pushes go out on their own small pool, after the request's transaction committed, so a slow
     * FCM never slows down a staff confirm. If the queue is full, the push is dropped (logged):
     * the app still shows the right state when it is opened.
     */
    @Bean(name = "pushExecutor")
    public Executor pushExecutor() {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(2);
        ex.setMaxPoolSize(4);
        ex.setQueueCapacity(1000);
        ex.setThreadNamePrefix("push-");
        ex.setRejectedExecutionHandler((r, e) -> log.warn("Push queue full, notification dropped"));
        ex.initialize();
        return ex;
    }
}
