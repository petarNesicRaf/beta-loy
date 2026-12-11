package com.beta.loyalty.service.redemption;

import com.beta.loyalty.domain.RedemptionRequest;
import com.beta.loyalty.domain.enums.RedemptionStatus;

/**
 * Every message the code-redemption flow shows to people, in Serbian (latin script), in one place
 * so customer and staff screens say the same thing about the same situation.
 */
public final class RedemptionCodeMessages {

    private RedemptionCodeMessages() {}

    // --- shown to staff (scanner) ---
    public static final String INVALID_FORMAT = "Kod mora da ima tačno 6 cifara.";
    public static final String NOT_FOUND = "Kod ne postoji. Proverite cifre i pokušajte ponovo.";
    public static final String WRONG_VENUE = "Ovaj kod ne važi u ovom lokalu.";
    public static final String EXPIRED = "Kod je istekao. Zamolite mušteriju da napravi novi kod.";
    public static final String ALREADY_USED = "Kod je već iskorišćen.";
    public static final String ALREADY_REJECTED = "Ovaj kod je već odbijen.";
    public static final String TOO_MANY_ATTEMPTS =
            "Previše pogrešnih kodova. Sačekajte nekoliko minuta pa pokušajte ponovo.";
    public static final String STAFF_NOT_ASSIGNED = "Niste dodeljeni ovom lokalu.";
    public static final String READY_TO_CONFIRM = "Proverite podatke i potvrdite nagradu.";
    public static final String CONFIRMED_STAFF = "Nagrada je potvrđena. Poeni su skinuti.";
    public static final String REJECTED_STAFF = "Zahtev je odbijen.";
    public static final String DAILY_LIMIT = "Mušterija je danas već iskoristila ovu nagradu maksimalan broj puta.";
    public static final String OUT_OF_STOCK = "Nagrade više nema na stanju.";
    public static final String CONFIRM_BY_SCANNING =
            "Ova nagrada se potvrđuje skeniranjem koda sa telefona mušterije.";
    public static final String OWN_REWARD = "Ne možete potvrditi sopstvenu nagradu. Neka je potvrdi drugi konobar.";

    public static String insufficientPoints(long balance, long cost) {
        return "Mušterija nema dovoljno poena (ima " + balance + ", potrebno " + cost + ").";
    }

    // --- shown to the customer (QR screen) ---
    public static final String SHOW_TO_STAFF = "Pokaži konobaru";
    public static final String CONFIRMED_CUSTOMER = "Nagrada je potvrđena. Uživajte!";
    public static final String REJECTED_CUSTOMER = "Konobar je odbio zahtev. Poeni vam nisu skinuti.";
    public static final String EXPIRED_CUSTOMER = "Kod je istekao. Poeni vam nisu skinuti. Napravite novi kod.";
    public static final String NO_ACTIVE_CODE = "Nemate kod u ovom lokalu.";
    public static final String REWARD_NOT_FOUND = "Nagrada ne postoji u ovom lokalu.";
    public static final String REWARD_NOT_ACTIVE = "Nagrada trenutno nije dostupna.";
    public static final String REWARD_NOT_STARTED = "Nagrada još nije dostupna.";
    public static final String REWARD_ENDED = "Nagrada više nije dostupna.";
    public static final String CUSTOMER_INSUFFICIENT_POINTS = "Nemate dovoljno poena za ovu nagradu.";
    public static final String CANNOT_CANCEL = "Kod više nije aktivan i ne može da se otkaže.";
    public static final String REDEMPTION_NOT_FOUND = "Zahtev ne postoji.";

    public static String alreadyHasActiveCode(String rewardName) {
        return "Već imate aktivan kod u ovom lokalu (" + rewardName
                + "). Iskoristite ga, otkažite ga ili sačekajte da istekne.";
    }

    /** Why a scanned code can't be used, for a request that is not usable right now. */
    public static String notUsableForStaff(RedemptionStatus effectiveStatus) {
        return switch (effectiveStatus) {
            case EXPIRED -> EXPIRED;
            case APPROVED, FULFILLED -> ALREADY_USED;
            case REJECTED -> ALREADY_REJECTED;
            case PENDING -> READY_TO_CONFIRM;
        };
    }

    public static String forCustomer(RedemptionStatus effectiveStatus) {
        return switch (effectiveStatus) {
            case PENDING -> SHOW_TO_STAFF;
            case APPROVED, FULFILLED -> CONFIRMED_CUSTOMER;
            case REJECTED -> REJECTED_CUSTOMER;
            case EXPIRED -> EXPIRED_CUSTOMER;
        };
    }

    /** The staff-facing outcome of a decision just made (APPROVE may have turned into REJECT). */
    public static String afterDecision(RedemptionRequest rr) {
        if (rr.getStatus() == RedemptionStatus.APPROVED) return CONFIRMED_STAFF;
        String reason = rr.getDecision() == null ? null : rr.getDecision().getReason();
        if (RedemptionDecisionService.REASON_DAILY_LIMIT.equals(reason)) return DAILY_LIMIT;
        if (RedemptionDecisionService.REASON_OUT_OF_STOCK.equals(reason)) return OUT_OF_STOCK;
        return REJECTED_STAFF;
    }

    /** Customer-facing reason for a rejection, when there is one worth showing. */
    public static String rejectReasonForCustomer(RedemptionRequest rr) {
        if (rr.getDecision() == null || rr.getDecision().getReason() == null) return null;
        String reason = rr.getDecision().getReason();
        if (RedemptionDecisionService.REASON_DAILY_LIMIT.equals(reason)) {
            return "Danas ste već iskoristili ovu nagradu maksimalan broj puta.";
        }
        if (RedemptionDecisionService.REASON_OUT_OF_STOCK.equals(reason)) return OUT_OF_STOCK;
        return reason;
    }
}
