package com.beta.loyalty.config;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * Guards the manual (non-QR) receipt entry switch. It lets a customer claim a receipt from
 * hand-typed PIB/amount without any Tax Administration check, so it is a fraud hole if it ever
 * reaches production. This fails startup rather than letting a misconfigured prod run with it on,
 * and logs a loud warning wherever it is enabled at all.
 */
@Component
public class ReceiptConfigValidator {

    private static final Logger log = LoggerFactory.getLogger(ReceiptConfigValidator.class);

    private final ReceiptProperties props;
    private final Environment env;

    public ReceiptConfigValidator(ReceiptProperties props, Environment env) {
        this.props = props;
        this.env = env;
    }

    @PostConstruct
    void validate() {
        if (!props.manualEntryEnabled()) {
            return;
        }
        boolean prod = Arrays.asList(env.getActiveProfiles()).contains("prod");
        if (prod) {
            throw new IllegalStateException(
                    "app.receipts.manual-entry-enabled must be false in prod - it lets customers "
                    + "claim hand-typed receipts with no Tax Administration verification");
        }
        log.warn("app.receipts.manual-entry-enabled=true - receipts can be claimed WITHOUT SUF "
                + "verification. Dev/test only; never enable this in production.");
    }
}
