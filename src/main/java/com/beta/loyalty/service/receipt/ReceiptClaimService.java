package com.beta.loyalty.service.receipt;

import com.beta.loyalty.security.CurrentUser;
import com.beta.loyalty.repository.auth.CustomerAuthRepository;
import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.ReceiptClaimAllocation;
import com.beta.loyalty.domain.enums.AllocationStatus;
import com.beta.loyalty.domain.enums.FriendshipStatus;
import com.beta.loyalty.domain.enums.LedgerSourceType;
import com.beta.loyalty.domain.enums.ReceiptClaimStatus;
import com.beta.loyalty.domain.enums.ReceiptStatus;
import com.beta.loyalty.domain.enums.ShareType;
import com.beta.loyalty.domain.enums.VenueStatus;
import com.beta.loyalty.domain.Receipt;
import com.beta.loyalty.domain.ReceiptClaim;
import com.beta.loyalty.domain.Venue;
import com.beta.loyalty.domain.PointsRule;
import com.beta.loyalty.dto.friends.FriendshipPair;
import com.beta.loyalty.exception.ConflictException;
import com.beta.loyalty.exception.ForbiddenException;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.repository.friends.CustomerFriendshipRepository;
import com.beta.loyalty.repository.receipt.ReceiptClaimAllocationRepository;
import com.beta.loyalty.service.points.PointsService;
import com.beta.loyalty.dto.receipt.ReceiptClaimAllocationResponse;
import com.beta.loyalty.dto.receipt.ReceiptClaimEqualSplitRequest;
import com.beta.loyalty.dto.receipt.ReceiptClaimRequest;
import com.beta.loyalty.dto.receipt.ReceiptClaimResponse;
import com.beta.loyalty.dto.receipt.ReceiptClaimSplitRequest;
import com.beta.loyalty.dto.receipt.ReceiptClaimSplitResponse;
import com.beta.loyalty.dto.receipt.SplitParticipantRequest;
import com.beta.loyalty.repository.points.PointsRuleRepository;
import com.beta.loyalty.repository.receipt.ReceiptClaimRepository;
import com.beta.loyalty.repository.receipt.ReceiptRepository;
import com.beta.loyalty.repository.venue.VenueRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ReceiptClaimService {
    private final ReceiptRepository receiptRepository;
    private final ReceiptClaimRepository claimRepository;
    private final ReceiptClaimAllocationRepository allocationRepository;
    private final CustomerAuthRepository customerAuthRepository;
    private final CustomerFriendshipRepository friendshipRepository;
    private final VenueRepository venueRepository;
    private final PointsService pointsService;
    private final PointsRuleRepository pointsRuleRepository;
    private final ReceiptDataResolver receiptDataResolver;
    private final org.springframework.context.ApplicationEventPublisher events;

    //scan tj ulazna tacka za racune
    //pravi racun, pravi claim,
    // prosledjuje point servisu, servis vraca zaradjene poene u ReceiptClaimResponse
    @Transactional
    public ReceiptClaimResponse claimIndividual(ReceiptClaimRequest req) {
        UUID customerId = CurrentUser.requirePrincipal().userId();

        // QR kod -> racun se svlaci sa SUF-a (poreska uprava); bez QR koda samo rucni unos (dev)
        var data = receiptDataResolver.resolve(req.qrRaw(), req.pib(), req.issuedAt(), req.amount(),
                req.currency(), req.externalReceiptId());

        // venueId is optional: without it, the venue is found by the receipt's PIB (see resolveVenue)
        Customer customerRef = customerAuthRepository.getReferenceById(customerId);
        Venue venueRef = resolveVenue(req.venueId(), data.pib());
        enforceRule(venueRef.getId(), data.issuedAt(), 1);

        // 1) compute receipt hash
        String receiptHash = receiptHash(venueRef, data);

        // ako racun ne postoji u bazi insertuje ga, u suprotnom je zakljucan
        Receipt receipt = lockOrCreateReceipt(venueRef, data.externalReceiptId(), data.issuedAt(),
                data.amount(), data.currency(), receiptHash);

        ClaimLookup lookup = lockOrCreateClaim(customerRef, venueRef, receipt);
        ReceiptClaim claim = lookup.claim();

        // If claim already finalized/approved earlier, return without re-awarding.
        // (Ledger idempotency also protects, but returning early is cleaner.)
        // todo bolje da vrati neuspesna transakcija nego 0 poena,uspesna
        if (claim.getFinalizedAt() != null) {
            // Our own earlier claim: idempotent repeat (0 new points). Someone else's: refused.
            boolean mine = claim.getInitiatorCustomer() == null
                    || customerId.equals(claim.getInitiatorCustomer().getId());
            if (!mine) throw new ConflictException("Receipt already claimed");
            return new ReceiptClaimResponse(receipt.getId(), claim.getId(), claim.getStatus().name(), 0L);
        }
        // A not-finalized claim is only ours to finish if this call just created it. One that
        // existed before is a split waiting for friends (or someone else's claim in progress):
        // finalizing it here would pay the whole receipt again on top of the split shares.
        if (!lookup.createdNow()) {
            throw new ConflictException("Receipt already claimed");
        }

        long points = calculatePoints(data.amount(), venueRef.getId());

        claim.setCalculatedPointsTotal(points);

        claim.setStatus(ReceiptClaimStatus.FINALIZED);
        claim.setFinalizedAt(java.time.OffsetDateTime.now());
        claimRepository.save(claim);

        // 5) award points (ledger idempotent by (sourceType, sourceId, customerId)). A small receipt
        // can be worth 0 points: it is still recorded (and can't be claimed again), nothing to earn.
        if (points > 0) {
            pointsService.earn(
                    customerId,
                    venueRef.getId(),
                    points,
                    LedgerSourceType.RECEIPT_CLAIM,
                    claim.getId()
            );
        }

        return new ReceiptClaimResponse(receipt.getId(), claim.getId(), claim.getStatus().name(), points);
    }

    private static String receiptHash(Venue venueRef, ReceiptDataResolver.VerifiedReceiptData data) {
        return ReceiptHashing.sha256ReceiptHash(
                venueRef.getId(),
                data.externalReceiptId(),
                data.qrRaw(),
                data.issuedAt().toInstant().toString(),
                data.amount().stripTrailingZeros().toPlainString(),
                data.currency()
        );
    }

    private Receipt lockOrCreateReceipt(Venue venueRef, String externalReceiptId, OffsetDateTime issuedAt,
                                         BigDecimal amount, String currency, String receiptHash) {
        // A fiscal receipt has a globally-unique invoice number - dedup on it across ALL venues so
        // a chain's shared PIB can't be used to claim the same receipt once per location. Manual
        // entries (dev only) have no invoice number and fall back to the per-venue hash.
        boolean hasInvoiceNo = externalReceiptId != null && !externalReceiptId.isBlank();
        var existing = hasInvoiceNo
                ? receiptRepository.findByExternalReceiptIdForUpdate(externalReceiptId)
                : receiptRepository.findForUpdate(venueRef.getId(), receiptHash);
        if (existing.isPresent()) return existing.get();

        // Not saveAndFlush + catch: a unique violation marks the transaction rollback-only, so a
        // concurrent first scan ended in a 500. Insert-if-absent never fails on a duplicate; the
        // loser just finds (and locks) the winner's row.
        receiptRepository.insertIfAbsent(venueRef.getTenant().getId(), venueRef.getId(), venueRef.getPib(),
                externalReceiptId, receiptHash, issuedAt, amount, currency);
        return reloadReceipt(hasInvoiceNo, externalReceiptId, venueRef.getId(), receiptHash)
                .orElseThrow(() -> new ConflictException("Receipt already claimed"));
    }

    private Optional<Receipt> reloadReceipt(boolean hasInvoiceNo, String externalReceiptId, UUID venueId, String hash) {
        return hasInvoiceNo
                ? receiptRepository.findByExternalReceiptIdForUpdate(externalReceiptId)
                : receiptRepository.findForUpdate(venueId, hash);
    }

    private record ClaimLookup(ReceiptClaim claim, boolean createdNow) {}

    private ClaimLookup lockOrCreateClaim(Customer customerRef, Venue venueRef, Receipt receipt) {
        // The receipt row is locked by the caller, so claims of one receipt are serialized: the
        // check-then-insert below can't race (no catch-and-retry, which would poison the transaction).
        var existing = claimRepository.findByReceipt_Id(receipt.getId());
        if (existing.isPresent()) return new ClaimLookup(existing.get(), false);

        ReceiptClaim created = new ReceiptClaim();
        created.setTenantId(venueRef.getTenant().getId());
        created.setVenue(venueRef);
        created.setReceipt(receipt);
        created.setInitiatorCustomer(customerRef);
        created.setStatus(ReceiptClaimStatus.FINALIZED); // will be overwritten anyway; safe default
        return new ClaimLookup(claimRepository.saveAndFlush(created), true);
    }




    /**
     * The venue's own limits from its active points rule (on top of the platform-wide receipt age
     * limit): a receipt must be claimed within claimWindowMinutes of being issued, and one receipt
     * can be shared by at most maxRecipientsPerReceipt people (initiator included). No rule: no
     * extra limits.
     */
    private void enforceRule(UUID venueId, OffsetDateTime issuedAt, int recipients) {
        PointsRule rule = pointsRuleRepository.findActiveByVenueId(venueId, OffsetDateTime.now()).orElse(null);
        if (rule == null) return;
        if (issuedAt != null && rule.getClaimWindowMinutes() > 0
                && issuedAt.isBefore(OffsetDateTime.now().minusMinutes(rule.getClaimWindowMinutes()))) {
            throw new ConflictException("This venue accepts receipts only within "
                    + rule.getClaimWindowMinutes() + " minutes of purchase");
        }
        if (rule.getMaxRecipientsPerReceipt() > 0 && recipients > rule.getMaxRecipientsPerReceipt()) {
            throw new IllegalArgumentException("This venue allows at most "
                    + rule.getMaxRecipientsPerReceipt() + " people per receipt (you included)");
        }
    }

    private long calculatePoints(BigDecimal amount, UUID venueId) {
        Optional<PointsRule> activeRule = pointsRuleRepository.findActiveByVenueId(venueId, OffsetDateTime.now());

        if (activeRule.isEmpty()) {
            // fallback: 1 point per 100
            return amount.divide(new BigDecimal("100"), 0, RoundingMode.FLOOR).longValue();
        }

        PointsRule rule = activeRule.get();
        BigDecimal raw = amount.multiply(rule.getBaseFactor());

        return switch (rule.getRoundingMode()) {
            case FLOOR   -> raw.setScale(0, RoundingMode.FLOOR).longValue();
            case CEIL    -> raw.setScale(0, RoundingMode.CEILING).longValue();
            case NEAREST -> raw.setScale(0, RoundingMode.HALF_UP).longValue();
        };
    }
    private String normalizePib(String pib) {
        if (pib == null) return null;
        // keep only digits (PIB is numeric)
        return pib.replaceAll("\\D", "");
    }

    // Finds the venue a receipt belongs to. If the client sent a venueId we use it (and verify its
    // PIB matches the receipt); otherwise we look the venue up by the receipt's PIB. A PIB belongs
    // to a company, so a chain yields several venues - that's ambiguous and we ask for a venueId.
    private Venue resolveVenue(UUID venueId, String receiptPib) {
        String reqPib = normalizePib(receiptPib);
        if (reqPib == null || reqPib.isBlank()) {
            throw new IllegalArgumentException("Receipt has no PIB");
        }

        if (venueId != null) {
            Venue venue = venueRepository.findByIdAndStatus(venueId, VenueStatus.ACTIVE)
                    .orElseThrow(() -> new NotFoundException("Venue not found or inactive"));
            String venuePib = normalizePib(venue.getPib());
            if (venuePib == null || venuePib.isBlank()) {
                throw new ConflictException("Venue PIB is not configured");
            }
            if (!venuePib.equals(reqPib)) {
                throw new IllegalArgumentException("Receipt PIB does not match venue");
            }
            return venue;
        }

        List<Venue> matches = venueRepository.findActiveByNormalizedPib(reqPib);
        if (matches.isEmpty()) {
            throw new ConflictException("No venue is registered for this receipt (PIB " + reqPib + ")");
        }
        if (matches.size() > 1) {
            throw new ConflictException("Several venues share this PIB - pick one and send its venueId");
        }
        return matches.get(0);
    }

    // ---------------------------------------------------------------------
    // Split claims: initiator scans a receipt and divides the points it's
    // worth among their friends. Each friend gets a PENDING allocation they
    // must accept (points awarded then) or decline (forfeited, not
    // redistributed) before the claim is FINALIZED.
    // ---------------------------------------------------------------------

    @Transactional
    public ReceiptClaimSplitResponse claimSplit(ReceiptClaimSplitRequest req) {
        UUID initiatorId = CurrentUser.requirePrincipal().userId();

        // De-dup participants and drop the initiator if they listed themselves - their share
        // is always the implicit remainder below, never a listed participant.
        LinkedHashMap<UUID, SplitParticipantRequest> byCustomer = new LinkedHashMap<>();
        for (SplitParticipantRequest p : req.participants()) {
            if (p.customerId() == null) throw new IllegalArgumentException("participant customerId is required");
            if (p.customerId().equals(initiatorId)) continue;
            byCustomer.putIfAbsent(p.customerId(), p);
        }
        List<SplitParticipantRequest> participants = List.copyOf(byCustomer.values());
        if (participants.isEmpty()) {
            throw new IllegalArgumentException("At least one friend other than yourself is required to split a receipt");
        }

        // Every participant must be an accepted friend of the initiator.
        for (SplitParticipantRequest p : participants) {
            FriendshipPair.Pair pair = FriendshipPair.canonical(initiatorId, p.customerId());
            boolean isFriend = friendshipRepository.findByCustomerAIdAndCustomerBId(pair.a(), pair.b())
                    .map(f -> f.getStatus() == FriendshipStatus.ACCEPTED)
                    .orElse(false);
            if (!isFriend) {
                throw new ConflictException("Customer " + p.customerId() + " is not an accepted friend");
            }
        }

        // Cheap local checks (participants, friendships) are done above - only now call SUF.
        var data = receiptDataResolver.resolve(req.qrRaw(), req.pib(), req.issuedAt(), req.amount(),
                req.currency(), req.externalReceiptId());

        Customer initiatorRef = customerAuthRepository.getReferenceById(initiatorId);
        Venue venueRef = resolveVenue(req.venueId(), data.pib());
        enforceRule(venueRef.getId(), data.issuedAt(), participants.size() + 1); // + initiator

        String receiptHash = receiptHash(venueRef, data);

        Receipt receipt = lockOrCreateReceipt(venueRef, data.externalReceiptId(), data.issuedAt(),
                data.amount(), data.currency(), receiptHash);

        ReceiptClaim claim = createSplitClaim(initiatorRef, venueRef, receipt);

        long totalPoints = calculatePoints(data.amount(), venueRef.getId());
        claim.setCalculatedPointsTotal(totalPoints);

        List<ReceiptClaimAllocation> allocations = new ArrayList<>();
        long allocatedToOthers = 0;

        if (req.shareType() == ShareType.EQUAL) {
            int totalShares = participants.size() + 1; // + initiator
            long perShare = totalPoints / totalShares; // floor; remainder goes to the initiator below
            for (SplitParticipantRequest p : participants) {
                ReceiptClaimAllocation a = newPendingAllocation(claim, p.customerId(), ShareType.EQUAL, null, perShare);
                allocations.add(a);
                allocatedToOthers += perShare;
            }
        } else { // CUSTOM
            BigDecimal shareSum = BigDecimal.ZERO;
            for (SplitParticipantRequest p : participants) {
                if (p.shareValue() == null) {
                    throw new IllegalArgumentException("shareValue is required for every participant when shareType is CUSTOM");
                }
                shareSum = shareSum.add(p.shareValue());
            }
            if (shareSum.compareTo(BigDecimal.ONE) > 0) {
                throw new IllegalArgumentException("Sum of participant shares cannot exceed 1.0");
            }
            for (SplitParticipantRequest p : participants) {
                long points = BigDecimal.valueOf(totalPoints)
                        .multiply(p.shareValue())
                        .setScale(0, RoundingMode.FLOOR)
                        .longValueExact();
                ReceiptClaimAllocation a = newPendingAllocation(claim, p.customerId(), ShareType.CUSTOM, p.shareValue(), points);
                allocations.add(a);
                allocatedToOthers += points;
            }
        }

        // The initiator takes whatever's left - this absorbs flooring remainders too, so no
        // points are ever lost - and is auto-accepted; they don't "accept" their own split.
        long initiatorPoints = totalPoints - allocatedToOthers;
        ReceiptClaimAllocation initiatorAllocation = new ReceiptClaimAllocation();
        initiatorAllocation.setReceiptClaim(claim);
        initiatorAllocation.setRecipientCustomer(initiatorRef);
        initiatorAllocation.setShareType(req.shareType());
        initiatorAllocation.setAllocatedPoints(initiatorPoints);
        initiatorAllocation.setStatus(AllocationStatus.ACCEPTED);
        initiatorAllocation.setRespondedAt(OffsetDateTime.now());
        allocations.add(initiatorAllocation);

        claim.getAllocations().addAll(allocations);
        claimRepository.saveAndFlush(claim); // cascades allocations, assigns their ids

        if (initiatorPoints > 0) {
            pointsService.earn(initiatorId, venueRef.getId(), initiatorPoints,
                    LedgerSourceType.RECEIPT_CLAIM, initiatorAllocation.getId());
        }

        // Each friend gets a push to accept their share (sent after commit).
        String fromName = initiatorRef.getDisplayName() != null ? initiatorRef.getDisplayName() : initiatorRef.getUsername();
        for (ReceiptClaimAllocation a : allocations) {
            if (a == initiatorAllocation) continue;
            events.publishEvent(new com.beta.loyalty.notification.PushEvents.SplitReceived(a.getRecipientCustomer().getId(), a.getId(),
                    claim.getId(), fromName, venueRef.getName(), a.getAllocatedPoints()));
        }

        return ReceiptClaimSplitResponse.from(claim);
    }

    // Convenience wrapper for the mobile "tick your friends" picker: a flat list of friend ids,
    // always EQUAL. Just reshapes into a ReceiptClaimSplitRequest and reuses claimSplit's logic
    // (friendship checks, receipt/claim locking, allocation math) as-is.
    @Transactional
    public ReceiptClaimSplitResponse claimSplitEqual(ReceiptClaimEqualSplitRequest req) {
        List<SplitParticipantRequest> participants = req.friendIds().stream()
                .map(friendId -> new SplitParticipantRequest(friendId, null))
                .toList();

        ReceiptClaimSplitRequest full = new ReceiptClaimSplitRequest(
                req.venueId(),
                req.pib(),
                req.qrRaw(),
                req.issuedAt(),
                req.amount(),
                req.currency(),
                req.externalReceiptId(),
                ShareType.EQUAL,
                participants
        );
        return claimSplit(full);
    }

    @Transactional
    public ReceiptClaimAllocationResponse respondToAllocation(UUID allocationId, boolean accept) {
        UUID me = CurrentUser.requirePrincipal().userId();

        // Lock the claim first (same as the expiry sweep and voiding), then read the share fresh.
        UUID claimId = allocationRepository.findClaimIdById(allocationId)
                .orElseThrow(() -> new NotFoundException("Split allocation not found"));
        claimRepository.findByIdForUpdate(claimId);
        ReceiptClaimAllocation allocation = allocationRepository.findById(allocationId)
                .orElseThrow(() -> new NotFoundException("Split allocation not found"));

        if (!allocation.getRecipientCustomer().getId().equals(me)) {
            throw new ForbiddenException("This split request is not addressed to you");
        }
        if (allocation.getStatus() != AllocationStatus.PENDING) {
            throw new ConflictException("This split request has already been responded to");
        }

        ReceiptClaim claim = allocation.getReceiptClaim();
        if (claim.getReceipt().getStatus() == com.beta.loyalty.domain.enums.ReceiptStatus.VOID) {
            throw new ConflictException("This receipt was voided");
        }

        allocation.setStatus(accept ? AllocationStatus.ACCEPTED : AllocationStatus.DECLINED);
        allocation.setRespondedAt(OffsetDateTime.now());
        allocationRepository.save(allocation);

        if (accept && allocation.getAllocatedPoints() > 0) {
            pointsService.earn(me, claim.getVenue().getId(), allocation.getAllocatedPoints(),
                    LedgerSourceType.RECEIPT_CLAIM, allocation.getId());
        }

        finalizeClaimIfAllResponded(claim);

        return ReceiptClaimAllocationResponse.from(allocation);
    }

    @Transactional(readOnly = true)
    public Page<ReceiptClaimAllocationResponse> listPendingAllocationsForMe(Pageable pageable) {
        UUID me = CurrentUser.requirePrincipal().userId();
        return allocationRepository.findPendingForRecipient(me, pageable)
                .map(ReceiptClaimAllocationResponse::from);
    }

    private ReceiptClaimAllocation newPendingAllocation(ReceiptClaim claim, UUID recipientCustomerId,
                                                          ShareType shareType, BigDecimal shareValue, long points) {
        Customer recipientRef = customerAuthRepository.findById(recipientCustomerId)
                .orElseThrow(() -> new NotFoundException("Customer not found: " + recipientCustomerId));
        ReceiptClaimAllocation a = new ReceiptClaimAllocation();
        a.setReceiptClaim(claim);
        a.setRecipientCustomer(recipientRef);
        a.setShareType(shareType);
        a.setShareValue(shareValue);
        a.setAllocatedPoints(points);
        a.setStatus(AllocationStatus.PENDING);
        return a;
    }

    // Every allocation on a receipt claim is created up front, so "everyone has responded"
    // is the only condition needed to close it out - there's nothing left pending.
    private void finalizeClaimIfAllResponded(ReceiptClaim claim) {
        boolean allResponded = claim.getAllocations().stream()
                .noneMatch(a -> a.getStatus() == AllocationStatus.PENDING);
        if (allResponded && claim.getStatus() == ReceiptClaimStatus.PENDING_SPLIT_ACCEPTANCE) {
            claim.setStatus(ReceiptClaimStatus.FINALIZED);
            claim.setFinalizedAt(OffsetDateTime.now());
            claimRepository.save(claim);
        }
    }

    // Sweeps split claims whose friends never responded: after the TTL, any still-PENDING
    // allocation is marked EXPIRED (its points are forfeited, never redistributed - same as a
    // DECLINE) and the claim is finalized so it stops hanging. Called by SplitClaimExpiryJob.
    @Transactional
    public int expireStaleSplitClaims(int ttlHours) {
        OffsetDateTime cutoff = OffsetDateTime.now().minusHours(ttlHours);
        List<UUID> staleIds = claimRepository.findIdsByStatusAndCreatedAtBefore(
                ReceiptClaimStatus.PENDING_SPLIT_ACCEPTANCE, cutoff);

        int expired = 0;
        for (UUID id : staleIds) {
            // Locked and re-checked: a friend may be accepting right now (see respondToAllocation).
            ReceiptClaim claim = claimRepository.findByIdForUpdate(id).orElse(null);
            if (claim == null || claim.getStatus() != ReceiptClaimStatus.PENDING_SPLIT_ACCEPTANCE) continue;
            for (ReceiptClaimAllocation a : claim.getAllocations()) {
                if (a.getStatus() == AllocationStatus.PENDING) {
                    a.setStatus(AllocationStatus.EXPIRED);
                    a.setRespondedAt(OffsetDateTime.now());
                    expired++;
                }
            }
            finalizeClaimIfAllResponded(claim);
        }
        return expired;
    }

    private ReceiptClaim createSplitClaim(Customer initiatorRef, Venue venueRef, Receipt receipt) {
        // Unlike lockOrCreateClaim (used by the individual-claim flow, which treats an existing
        // claim as idempotent success), a split explicitly refuses to piggyback on any claim -
        // individual or split - that already exists for this receipt.
        if (claimRepository.existsByReceipt_Id(receipt.getId())) {
            throw new ConflictException("Receipt already claimed");
        }
        try {
            ReceiptClaim claim = new ReceiptClaim();
            claim.setTenantId(venueRef.getTenant().getId());
            claim.setVenue(venueRef);
            claim.setReceipt(receipt);
            claim.setInitiatorCustomer(initiatorRef);
            claim.setStatus(ReceiptClaimStatus.PENDING_SPLIT_ACCEPTANCE);
            return claimRepository.saveAndFlush(claim);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("Receipt already claimed");
        }
    }

}
