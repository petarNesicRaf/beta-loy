package com.beta.loyalty.service.points;

import com.beta.loyalty.repository.auth.CustomerAuthRepository;
import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.enums.LedgerSourceType;
import com.beta.loyalty.domain.enums.LedgerType;
import com.beta.loyalty.domain.PointsAccount;
import com.beta.loyalty.domain.PointsLedgerEntry;
import com.beta.loyalty.domain.Venue;
import com.beta.loyalty.repository.points.PointsAccountRepository;
import com.beta.loyalty.repository.points.PointsLedgerEntryRepository;
import com.beta.loyalty.repository.venue.VenueRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class PointsService {
    private final PointsAccountRepository pointsAccountRepository;
    private final PointsLedgerEntryRepository ledgerRepository;
    private final CustomerAuthRepository customerAuthRepository;
    private final VenueRepository venueRepository;


    @Transactional
    public void earn(UUID customerId, UUID venueId, long points,
                     LedgerSourceType sourceType, UUID sourceId) {

        if (points <= 0) throw new IllegalArgumentException("points must be > 0");

        applyDelta(customerId, venueId, points, LedgerType.EARN, sourceType, sourceId);
    }
    /**
     * Core pipeline:
     * 1) idempotency check
     * 2) lock or create account
     * 3) validate sufficient funds (for spend)
     * 4) create ledger entry
     * 5) update balance
     */
    private void applyDelta(UUID customerId, UUID venueId, long delta,
                            LedgerType ledgerType,
                            LedgerSourceType sourceType, UUID sourceId) {

        // 1) Idempotency (fast path)
        //tip transakcije, id-racuna, customer-id
        if (ledgerRepository.existsBySourceTypeAndSourceIdAndCustomerId(sourceType, sourceId, customerId)) {
            return;
        }

        // Use references for performance; will throw if missing when flushed
        Customer customerRef = customerAuthRepository.getReferenceById(customerId);
        Venue venueRef = venueRepository.getReferenceById(venueId);

        // (optional but recommended) ensure venue is ACTIVE for customer flows:
        // if (!venueRepository.existsByIdAndStatus(venueId, VenueStatus.ACTIVE)) throw ...

        // 2) Lock or create account (concurrency-safe)
        //kreiraj ili nadji account za poseban venue
        PointsAccount account = lockOrCreateAccount(customerRef, venueRef);

        // 3) For spend, prevent negative
        long newBalance = account.getCurrentBalance() + delta;
        if (newBalance < 0) {
            throw new com.beta.loyalty.exception.ConflictException("Insufficient points");
        }

        // 4) Create ledger entry
        //nakon svake transakcije cuvaj to u ledger
        PointsLedgerEntry entry = new PointsLedgerEntry();
        entry.setPointsAccount(account);
        entry.setCustomer(customerRef);
        entry.setVenue(venueRef);
        entry.setType(ledgerType);
        entry.setPointsDelta(delta);
        entry.setSourceType(sourceType);
        entry.setSourceId(sourceId);
        entry.setTenantId(venueRef.getTenant().getId());

        // 4b) TenantOwnedEntity: derive tenant from venue (if your TenantOwnedEntity requires it)
        // If your TenantOwnedEntity has setTenantId(UUID) or setTenant(Tenant), set it here:
//        Tenant tenant = venueRef.getTenant(); // derived, hidden from customer
        // entry.setTenant(tenant); or entry.setTenantId(tenant.getId());  <-- adapt to your base class

        ledgerRepository.save(entry);

        // 5) Update balance
        account.setCurrentBalance(newBalance);
        pointsAccountRepository.save(account);
    }
    /**
     * Pessimistic lock when existing, create if missing.
     * Uses UNIQUE (customer_id, venue_id) to handle concurrent create safely.
     */
    private PointsAccount lockOrCreateAccount(Customer customer, Venue venue) {
        // Try lock existing first
        var locked = pointsAccountRepository.findForUpdate(customer.getId(), venue.getId());
        if (locked.isPresent()) return locked.get();

        // Not found: create. Insert-if-absent instead of save + catch: a unique violation would
        // mark the whole transaction rollback-only (a 500 for a concurrent first earn).
        pointsAccountRepository.insertIfAbsent(customer.getId(), venue.getId());
        return pointsAccountRepository.findForUpdate(customer.getId(), venue.getId())
                .orElseThrow(() -> new IllegalStateException("PointsAccount missing after insert"));
    }

    /**
     * Takes back a receipt credit (the receipt was voided). Idempotent: the reversal is keyed as
     * (MANUAL_ADJUSTMENT, same sourceId, same customer). Never below zero: if the customer already
     * spent the points, only what is left is taken. Returns how many points were taken back.
     */
    @Transactional
    public long reverseEarn(PointsLedgerEntry credit) {
        UUID customerId = credit.getCustomer().getId();
        if (credit.getPointsDelta() <= 0
                || ledgerRepository.existsBySourceTypeAndSourceIdAndCustomerId(
                        LedgerSourceType.MANUAL_ADJUSTMENT, credit.getSourceId(), customerId)) {
            return 0;
        }
        PointsAccount account = pointsAccountRepository.findForUpdate(customerId, credit.getVenue().getId())
                .orElseThrow(() -> new IllegalStateException("PointsAccount missing"));
        long taken = Math.min(credit.getPointsDelta(), Math.max(account.getCurrentBalance(), 0));

        PointsLedgerEntry entry = new PointsLedgerEntry();
        entry.setPointsAccount(account);
        entry.setCustomer(account.getCustomer());
        entry.setVenue(account.getVenue());
        entry.setType(LedgerType.ADJUST);
        entry.setPointsDelta(-taken);
        entry.setSourceType(LedgerSourceType.MANUAL_ADJUSTMENT);
        entry.setSourceId(credit.getSourceId());
        entry.setTenantId(credit.getTenantId());
        ledgerRepository.save(entry);

        account.setCurrentBalance(account.getCurrentBalance() - taken);
        pointsAccountRepository.save(account);
        return taken;
    }

    /**
     * Locks the customer's points account at this venue for the rest of the transaction (the same
     * lock the debit takes later, just earlier), so checks done before the debit - like the
     * per-day reward limit - can't be passed by two approvals at once. No account: no-op.
     */
    @Transactional
    public void lockAccount(UUID customerId, UUID venueId) {
        pointsAccountRepository.findForUpdate(customerId, venueId);
    }

    //todo refactor metodu
    @Transactional
    public void debitForRedemption(UUID tenantId, UUID customerId, UUID venueId, UUID redemptionRequestId, long pointsCost) {

        PointsAccount pa = pointsAccountRepository.findForUpdate(customerId, venueId)
                .orElseThrow(() -> new IllegalStateException("PointsAccount missing"));

        // Already debited (a retry): nothing to do, whatever the balance is now.
        if (ledgerRepository.existsBySourceTypeAndSourceIdAndCustomerId(
                LedgerSourceType.REDEMPTION_REQUEST, redemptionRequestId, customerId)) {
            return;
        }

        if (pa.getCurrentBalance() < pointsCost) {
            throw new com.beta.loyalty.exception.ConflictException("Insufficient points");
        }

        PointsLedgerEntry entry = new PointsLedgerEntry();
        entry.setTenantId(tenantId);
        entry.setPointsAccount(pa);
        entry.setVenue(pa.getVenue());
        entry.setCustomer(pa.getCustomer());
        entry.setType(LedgerType.DEBIT);
        //smanji u ledger
        entry.setPointsDelta(-pointsCost);
        entry.setSourceType(LedgerSourceType.REDEMPTION_REQUEST);
        entry.setSourceId(redemptionRequestId);

        ledgerRepository.save(entry);
        //smanji points acc
        pa.setCurrentBalance(pa.getCurrentBalance() - pointsCost);
        pointsAccountRepository.save(pa);
    }

}
