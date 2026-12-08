package com.beta.loyalty.service.staff;

import com.beta.loyalty.domain.enums.StaffJoinRequestStatus;

/** Serbian (latin) texts of the staff join flow, shown to people as is. */
public final class StaffJoinMessages {

    private StaffJoinMessages() {}

    public static final String CODE_NOT_FOUND = "Kod lokala ne postoji. Proverite ga sa vlasnikom.";
    public static final String VENUE_INACTIVE = "Lokal trenutno nije aktivan.";
    public static final String TOO_MANY_ATTEMPTS = "Previše pogrešnih kodova. Pokušajte ponovo kasnije.";
    public static final String ALREADY_STAFF_HERE = "Već radite u ovom lokalu.";
    public static final String TOO_MANY_PENDING =
            "Lokal ima previše zahteva na čekanju. Zamolite vlasnika da ih pregleda.";
    public static final String REQUEST_NOT_FOUND = "Zahtev ne postoji.";
    public static final String NOT_PENDING = "Zahtev je već rešen.";
    public static final String ALREADY_OWNER = "Već ste vlasnik u ovoj firmi.";
    public static final String TOO_MANY_REQUESTS = "Poslali ste previše zahteva. Pokušajte ponovo za sat vremena.";

    public static String alreadyStaffInTenant(String venueName) {
        return "Ova osoba već radi u lokalu „" + venueName + "“ iste firme. "
                + "U ovoj verziji jedna osoba može da radi u jednom lokalu firme.";
    }

    public static String forPerson(StaffJoinRequestStatus status) {
        return switch (status) {
            case PENDING -> "Zahtev je poslat. Čeka se odobrenje vlasnika.";
            case APPROVED -> "Vlasnik je odobrio zahtev. Možete da uđete kao konobar.";
            case REJECTED -> "Vlasnik je odbio zahtev.";
            case CANCELLED -> "Zahtev je otkazan.";
        };
    }
}
