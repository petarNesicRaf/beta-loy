package com.beta.loyalty.service.receipt;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically expires split receipt-claims whose invited friends never responded, so their
 * allocations don't stay PENDING (and the claim PENDING_SPLIT_ACCEPTANCE) forever. The initiator
 * already got their own share at scan time; the unanswered shares are simply forfeited.
 */
@Component
public class SplitClaimExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(SplitClaimExpiryJob.class);

    private final ReceiptClaimService receiptClaimService;

    @Value("${app.receipts.split-ttl-hours:72}")
    private int splitTtlHours;

    public SplitClaimExpiryJob(ReceiptClaimService receiptClaimService) {
        this.receiptClaimService = receiptClaimService;
    }

    // Hourly; the TTL (default 72h) decides what's actually stale, so the exact cadence is cheap.
    @Scheduled(fixedDelayString = "${app.receipts.split-expiry-sweep-ms:3600000}")
    public void sweep() {
        try {
            int expired = receiptClaimService.expireStaleSplitClaims(splitTtlHours);
            if (expired > 0) {
                log.info("Expired {} stale split allocation(s) past {}h", expired, splitTtlHours);
            }
        } catch (Exception e) {
            log.error("Split-claim expiry sweep failed", e);
        }
    }
}
