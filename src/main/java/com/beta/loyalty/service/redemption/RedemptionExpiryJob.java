package com.beta.loyalty.service.redemption;

import com.beta.loyalty.repository.redemption.RedemptionRequestRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;

/**
 * Pending redemption requests expire 5 minutes after they're created. The staff pending list
 * already hides expired ones, but without this they'd stay PENDING in the table forever. This
 * flips them to EXPIRED in bulk so the data stays clean.
 */
@Component
public class RedemptionExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(RedemptionExpiryJob.class);

    private final RedemptionRequestRepository redemptionRequestRepository;

    public RedemptionExpiryJob(RedemptionRequestRepository redemptionRequestRepository) {
        this.redemptionRequestRepository = redemptionRequestRepository;
    }

    // No @Transactional here: the update runs in the repository method's own transaction, so a
    // failure is caught and logged once below instead of resurfacing as UnexpectedRollbackException.
    @Scheduled(fixedDelayString = "${app.redemptions.expiry-sweep-ms:60000}")
    public void sweep() {
        try {
            int expired = redemptionRequestRepository.expireStalePending(OffsetDateTime.now());
            if (expired > 0) {
                log.info("Expired {} stale pending redemption request(s)", expired);
            }
        } catch (Exception e) {
            log.error("Redemption expiry sweep failed", e);
        }
    }
}
