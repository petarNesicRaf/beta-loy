package com.beta.loyalty.config;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * app.dev.staff-shortcut-enabled lets any signed-in person make themselves staff or owner of any
 * venue. Refuse to start with it on under prod; warn loudly anywhere else.
 */
@Component
public class DevShortcutConfigValidator {

    private static final Logger log = LoggerFactory.getLogger(DevShortcutConfigValidator.class);

    private final Environment env;

    public DevShortcutConfigValidator(Environment env) {
        this.env = env;
    }

    @PostConstruct
    void validate() {
        if (!env.getProperty("app.dev.staff-shortcut-enabled", Boolean.class, false)) return;
        if (Arrays.asList(env.getActiveProfiles()).contains("prod")) {
            throw new IllegalStateException("app.dev.staff-shortcut-enabled must be false in prod - "
                    + "it lets anyone make themselves staff/owner of any venue");
        }
        log.warn("app.dev.staff-shortcut-enabled=true - POST /api/v1/customer/dev/staff/become is open. "
                + "Test environments only.");
    }
}
