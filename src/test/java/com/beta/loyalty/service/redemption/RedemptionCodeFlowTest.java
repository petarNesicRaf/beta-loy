package com.beta.loyalty.service.redemption;

import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.PointsAccount;
import com.beta.loyalty.domain.RedemptionRequest;
import com.beta.loyalty.domain.Reward;
import com.beta.loyalty.domain.StaffUser;
import com.beta.loyalty.domain.Tenant;
import com.beta.loyalty.domain.Venue;
import com.beta.loyalty.domain.enums.DecisionType;
import com.beta.loyalty.domain.enums.RedemptionStatus;
import com.beta.loyalty.domain.enums.RewardStatus;
import com.beta.loyalty.dto.redemption.RedemptionCodeResponse;
import com.beta.loyalty.dto.redemption.StaffRedemptionCodeResponse;
import com.beta.loyalty.exception.ConflictException;
import com.beta.loyalty.exception.ForbiddenException;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.exception.TooManyRequestsException;
import com.beta.loyalty.repository.customer.CustomerRepository;
import com.beta.loyalty.repository.points.PointsAccountRepository;
import com.beta.loyalty.repository.redemption.RedemptionRequestRepository;
import com.beta.loyalty.repository.reward.RewardRepository;
import com.beta.loyalty.repository.staff.StaffUserRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import com.beta.loyalty.security.ratelimit.RedisCounter;
import com.beta.loyalty.service.points.PointsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The rules of the QR / 6-digit code redemption flow, end to end through the customer and staff
 * services, over an in-memory stand-in for the repositories (and for Redis in the guard).
 */
class RedemptionCodeFlowTest {

    private final UUID venueA = UUID.randomUUID();
    private final UUID venueB = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();
    private final UUID staffA = UUID.randomUUID();
    private final UUID staffA2 = UUID.randomUUID();
    private final UUID staffB = UUID.randomUUID();

    private final List<RedemptionRequest> store = new ArrayList<>();
    private final Map<UUID, Long> balanceByVenue = new HashMap<>();
    private final Map<String, Long> redis = new HashMap<>();
    private final Set<String> assignments = new HashSet<>();

    private Reward coffeeA;
    private Reward cakeA;
    private Reward coffeeB;

    private RedemptionRequestRepository rrRepo;
    private StaffUserRepository staffRepo;
    private PointsService pointsService;
    private CustomerRedemptionCodeService customerService;
    private StaffRedemptionCodeService staffService;
    private RedemptionDecisionService decisionService;
    private final List<Object> published = new ArrayList<>();

    @BeforeEach
    void setUp() {
        Tenant tenant = new Tenant();
        tenant.setId(UUID.randomUUID());
        Venue a = venue(venueA, tenant);
        Venue b = venue(venueB, tenant);
        coffeeA = reward(a, "Kafa", 100);
        cakeA = reward(a, "Kolač", 150);
        coffeeB = reward(b, "Kafa", 100);

        Customer customer = new Customer();
        customer.setId(customerId);
        customer.setDisplayName("Ana Anić");
        customer.setUsername("ana");

        balanceByVenue.put(venueA, 500L);
        balanceByVenue.put(venueB, 500L);
        assignments.add(staffA + "/" + venueA);
        assignments.add(staffA2 + "/" + venueA);
        assignments.add(staffB + "/" + venueB);

        RewardRepository rewardRepo = mock(RewardRepository.class);
        for (Reward r : List.of(coffeeA, cakeA, coffeeB)) {
            when(rewardRepo.findByIdAndVenueId(r.getId(), r.getVenue().getId())).thenReturn(Optional.of(r));
        }

        CustomerRepository customerRepo = mock(CustomerRepository.class);
        when(customerRepo.getReferenceById(customerId)).thenReturn(customer);

        PointsAccountRepository paRepo = mock(PointsAccountRepository.class);
        when(paRepo.findBalance(eq(customerId), any())).thenAnswer(inv -> Optional.ofNullable(balanceByVenue.get((UUID) inv.getArgument(1))));
        when(paRepo.findForUpdate(eq(customerId), any())).thenAnswer(inv -> {
            Long bal = balanceByVenue.get((UUID) inv.getArgument(1));
            if (bal == null) return Optional.empty();
            PointsAccount pa = new PointsAccount();
            pa.setCurrentBalance(bal);
            return Optional.of(pa);
        });

        pointsService = mock(PointsService.class);
        doAnswer(inv -> {
            UUID venue = inv.getArgument(2);
            long cost = inv.getArgument(4);
            if (balanceByVenue.get(venue) < cost) throw new ConflictException("Insufficient points");
            balanceByVenue.merge(venue, -cost, Long::sum);
            return null;
        }).when(pointsService).debitForRedemption(any(), eq(customerId), any(), any(), anyLong());

        VenueStaffAssignmentRepository assignRepo = mock(VenueStaffAssignmentRepository.class);
        when(assignRepo.isAssignedOrOwner(any(), any())).thenCallRealMethod();
        when(assignRepo.existsByStaffUserIdAndVenueIdAndActiveTrue(any(), any()))
                .thenAnswer(inv -> assignments.contains(inv.getArgument(0) + "/" + inv.getArgument(1)));

        StaffUserRepository staffRepo = mock(StaffUserRepository.class);
        when(staffRepo.getReferenceById(any())).thenAnswer(inv -> {
            StaffUser s = new StaffUser();
            s.setId(inv.getArgument(0));
            return s;
        });

        rrRepo = inMemoryRedemptions();

        RedisCounter counter = mock(RedisCounter.class);
        when(counter.get(anyString())).thenAnswer(inv -> redis.getOrDefault((String) inv.getArgument(0), 0L));
        when(counter.increment(anyString(), anyLong())).thenAnswer(inv -> redis.merge(inv.getArgument(0), 1L, Long::sum));
        RedemptionCodeGuard guard = new RedemptionCodeGuard(counter, 10, 30, 600);

        decisionService = new RedemptionDecisionService(
                rrRepo, assignRepo, rewardRepo, staffRepo, pointsService, published::add);
        customerService = new CustomerRedemptionCodeService(
                rewardRepo, rrRepo, customerRepo, paRepo, new RedemptionCodeGenerator(),
                mock(com.beta.loyalty.repository.venue.VenueRepository.class));
        this.staffRepo = staffRepo;
        staffService = new StaffRedemptionCodeService(rrRepo, assignRepo, paRepo, decisionService, guard, staffRepo);
    }

    // ---------------------------------------------------------------- customer creates a code

    @Nested
    @DisplayName("Mušterija pravi kod")
    class CustomerCreates {

        @Test
        void codeIs6DigitsWithQrValidFor5MinutesAndPointsAreNotTaken() {
            RedemptionCodeResponse r = customerService.create(customerId, venueA, coffeeA.getId());

            assertThat(r.code()).matches("\\d{6}");
            assertThat(r.qrPayload()).isEqualTo("LOYAL-RWD:" + r.code());
            assertThat(r.status()).isEqualTo(RedemptionStatus.PENDING);
            assertThat(r.message()).isEqualTo("Pokaži konobaru");
            assertThat(r.rewardName()).isEqualTo("Kafa");
            assertThat(r.pointsCost()).isEqualTo(100);
            assertThat(r.expiresAt()).isEqualTo(r.requestedAt().plusMinutes(5));
            verify(pointsService, never()).debitForRedemption(any(), any(), any(), any(), anyLong());
            assertThat(balanceByVenue.get(venueA)).isEqualTo(500);
        }

        @Test
        void onlyOneActiveCodePerVenue() {
            RedemptionCodeResponse first = customerService.create(customerId, venueA, coffeeA.getId());

            // same reward again (double tap / reopened app): same code, no second request
            RedemptionCodeResponse again = customerService.create(customerId, venueA, coffeeA.getId());
            assertThat(again.id()).isEqualTo(first.id());
            assertThat(again.code()).isEqualTo(first.code());

            // another reward in the same venue: refused while the first code is active
            assertThatThrownBy(() -> customerService.create(customerId, venueA, cakeA.getId()))
                    .isInstanceOf(ConflictException.class)
                    .hasMessageContaining("Već imate aktivan kod u ovom lokalu");

            // another venue: allowed
            assertThat(customerService.create(customerId, venueB, coffeeB.getId()).status())
                    .isEqualTo(RedemptionStatus.PENDING);
            assertThat(store).hasSize(2);
        }

        @Test
        void codeSurvivesLeavingTheApp() {
            RedemptionCodeResponse created = customerService.create(customerId, venueA, coffeeA.getId());

            RedemptionCodeResponse reopened = customerService.current(customerId, venueA).orElseThrow();
            assertThat(reopened.id()).isEqualTo(created.id());
            assertThat(reopened.code()).isEqualTo(created.code());
            assertThat(customerService.current(customerId, venueB)).isEmpty();
        }

        @Test
        void notEnoughPointsIsRefusedUpFront() {
            balanceByVenue.put(venueA, 50L);
            assertThatThrownBy(() -> customerService.create(customerId, venueA, coffeeA.getId()))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage("Nemate dovoljno poena za ovu nagradu.");
        }

        @Test
        void cancellingTakesNothingAndEndsTheCode() {
            RedemptionCodeResponse r = customerService.create(customerId, venueA, coffeeA.getId());

            RedemptionCodeResponse cancelled = customerService.cancel(customerId, r.id());

            assertThat(cancelled.status()).isEqualTo(RedemptionStatus.EXPIRED);
            assertThat(cancelled.canCreateNew()).isTrue();
            verify(pointsService, never()).debitForRedemption(any(), any(), any(), any(), anyLong());
            assertThatThrownBy(() -> staffService.confirm(staffA, venueA, r.code()))
                    .isInstanceOf(ConflictException.class)
                    .hasMessageContaining("istekao");
        }
    }

    // ---------------------------------------------------------------- expiry

    @Nested
    @DisplayName("Istekao kod")
    class Expiry {

        @Test
        void expiredCodeShowsAsExpiredEverywhereAndANewOneCanBeMade() {
            RedemptionCodeResponse r = customerService.create(customerId, venueA, coffeeA.getId());
            expire(r.id()); // the 5 minutes are up, the sweep job has not run yet

            RedemptionCodeResponse customerView = customerService.current(customerId, venueA).orElseThrow();
            assertThat(customerView.status()).isEqualTo(RedemptionStatus.EXPIRED);
            assertThat(customerView.message()).contains("Kod je istekao");
            assertThat(customerView.canCreateNew()).isTrue();

            assertThatThrownBy(() -> staffService.preview(staffA, venueA, r.code()))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage(RedemptionCodeMessages.EXPIRED);
            assertThatThrownBy(() -> staffService.confirm(staffA, venueA, r.code()))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage(RedemptionCodeMessages.EXPIRED);
            verify(pointsService, never()).debitForRedemption(any(), any(), any(), any(), anyLong());

            // one tap makes a new code, even for a different reward
            RedemptionCodeResponse fresh = customerService.create(customerId, venueA, cakeA.getId());
            assertThat(fresh.id()).isNotEqualTo(r.id());
            assertThat(fresh.status()).isEqualTo(RedemptionStatus.PENDING);
            // the old row is left to the sweep job (writing it here could deadlock with a confirm)
            assertThat(find(r.id()).effectiveStatus(java.time.OffsetDateTime.now())).isEqualTo(RedemptionStatus.EXPIRED);
        }
    }

    // ---------------------------------------------------------------- staff scanner

    @Nested
    @DisplayName("Konobar skenira")
    class StaffScans {

        @Test
        void previewShowsCustomerRewardCostAndBalanceAfter() {
            RedemptionCodeResponse r = customerService.create(customerId, venueA, coffeeA.getId());

            StaffRedemptionCodeResponse p = staffService.preview(staffA, venueA, r.qrPayload());

            assertThat(p.customerName()).isEqualTo("Ana Anić");
            assertThat(p.customerUsername()).isEqualTo("ana");
            assertThat(p.rewardName()).isEqualTo("Kafa");
            assertThat(p.pointsCost()).isEqualTo(100);
            assertThat(p.currentBalance()).isEqualTo(500);
            assertThat(p.balanceAfter()).isEqualTo(400);
            assertThat(p.canConfirm()).isTrue();
            verify(pointsService, never()).debitForRedemption(any(), any(), any(), any(), anyLong());
        }

        @Test
        void confirmTakesPointsShowsConfirmedToCustomerAndRemembersTheStaffMember() {
            RedemptionCodeResponse r = customerService.create(customerId, venueA, coffeeA.getId());

            StaffRedemptionCodeResponse result = staffService.confirm(staffA, venueA, r.code());

            assertThat(result.status()).isEqualTo(RedemptionStatus.APPROVED);
            assertThat(result.currentBalance()).isEqualTo(400);
            assertThat(balanceByVenue.get(venueA)).isEqualTo(400);

            RedemptionRequest stored = find(r.id());
            assertThat(stored.getDecision().getDecision()).isEqualTo(DecisionType.APPROVE);
            assertThat(stored.getDecision().getStaffUser().getId()).isEqualTo(staffA);

            RedemptionCodeResponse customerView = customerService.current(customerId, venueA).orElseThrow();
            assertThat(customerView.status()).isEqualTo(RedemptionStatus.APPROVED);
            assertThat(customerView.message()).isEqualTo("Nagrada je potvrđena. Uživajte!");
        }

        @Test
        void confirmAndRejectNotifyTheCustomer() {
            RedemptionCodeResponse r = customerService.create(customerId, venueA, coffeeA.getId());
            staffService.confirm(staffA, venueA, r.code());
            RedemptionCodeResponse r2 = customerService.create(customerId, venueA, cakeA.getId());
            staffService.reject(staffA, venueA, r2.code(), "Nema više kolača");

            assertThat(published).hasSize(2);
            var approved = (com.beta.loyalty.notification.PushEvents.RedemptionDecided) published.get(0);
            assertThat(approved.customerId()).isEqualTo(customerId);
            assertThat(approved.approved()).isTrue();
            assertThat(approved.rewardName()).isEqualTo("Kafa");
            var rejected = (com.beta.loyalty.notification.PushEvents.RedemptionDecided) published.get(1);
            assertThat(rejected.approved()).isFalse();
            assertThat(rejected.reason()).isEqualTo("Nema više kolača");
        }

        @Test
        void rejectTakesNothing() {
            RedemptionCodeResponse r = customerService.create(customerId, venueA, coffeeA.getId());

            StaffRedemptionCodeResponse result = staffService.reject(staffA, venueA, r.code(), "Nema više kafe");

            assertThat(result.status()).isEqualTo(RedemptionStatus.REJECTED);
            assertThat(find(r.id()).getDecision().getStaffUser().getId()).isEqualTo(staffA);
            verify(pointsService, never()).debitForRedemption(any(), any(), any(), any(), anyLong());
            RedemptionCodeResponse customerView = customerService.current(customerId, venueA).orElseThrow();
            assertThat(customerView.status()).isEqualTo(RedemptionStatus.REJECTED);
            assertThat(customerView.rejectReason()).isEqualTo("Nema više kafe");
        }

        @Test
        void codeRequestCannotBeApprovedFromTheOldQueueWithoutScanning() {
            RedemptionCodeResponse r = customerService.create(customerId, venueA, coffeeA.getId());

            assertThatThrownBy(() -> decisionService.decide(staffA, r.id(),
                    new com.beta.loyalty.dto.redemption.DecideRedemptionRequest(
                            com.beta.loyalty.domain.enums.DecisionType.APPROVE, null)))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage(RedemptionCodeMessages.CONFIRM_BY_SCANNING);
            verify(pointsService, never()).debitForRedemption(any(), any(), any(), any(), anyLong());
            assertThat(staffService.confirm(staffA, venueA, r.code()).status()).isEqualTo(RedemptionStatus.APPROVED);
        }

        @Test
        void codeCanBeUsedOnlyOnce() {
            RedemptionCodeResponse r = customerService.create(customerId, venueA, coffeeA.getId());
            staffService.confirm(staffA, venueA, r.code());

            assertThatThrownBy(() -> staffService.confirm(staffA, venueA, r.code()))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage("Kod je već iskorišćen.");
            assertThatThrownBy(() -> staffService.preview(staffA, venueA, r.code()))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage("Kod je već iskorišćen.");
            verify(pointsService, times(1)).debitForRedemption(any(), any(), any(), any(), anyLong());
        }

        @Test
        void twoStaffConfirmingTheSameCodeOnlyOneSucceeds() {
            RedemptionCodeResponse r = customerService.create(customerId, venueA, coffeeA.getId());
            // Both scanned it and see it as confirmable...
            assertThat(staffService.preview(staffA, venueA, r.code()).canConfirm()).isTrue();
            assertThat(staffService.preview(staffA2, venueA, r.code()).canConfirm()).isTrue();

            // ...both press "Potvrdi". confirm reads the request with SELECT ... FOR UPDATE on
            // status = PENDING, so the second one is serialized behind the first and no longer
            // finds it PENDING.
            staffService.confirm(staffA, venueA, r.code());
            assertThatThrownBy(() -> staffService.confirm(staffA2, venueA, r.code()))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage("Kod je već iskorišćen.");

            verify(rrRepo, times(2)).findPendingByVenueAndCodeForUpdate(venueA, r.code());
            verify(pointsService, times(1)).debitForRedemption(any(), any(), any(), any(), anyLong());
            assertThat(balanceByVenue.get(venueA)).isEqualTo(400);
            assertThat(find(r.id()).getDecision().getStaffUser().getId()).isEqualTo(staffA);
        }

        @Test
        void codeOnlyWorksInItsOwnVenue() {
            RedemptionCodeResponse r = customerService.create(customerId, venueA, coffeeA.getId());

            assertThatThrownBy(() -> staffService.preview(staffB, venueB, r.code()))
                    .isInstanceOf(ForbiddenException.class)
                    .hasMessage("Ovaj kod ne važi u ovom lokalu.");
            assertThatThrownBy(() -> staffService.confirm(staffB, venueB, r.code()))
                    .isInstanceOf(ForbiddenException.class)
                    .hasMessage("Ovaj kod ne važi u ovom lokalu.");
            // and staff of venue B can't just pass venue A's id
            assertThatThrownBy(() -> staffService.confirm(staffB, venueA, r.code()))
                    .isInstanceOf(ForbiddenException.class)
                    .hasMessage("Niste dodeljeni ovom lokalu.");

            verify(pointsService, never()).debitForRedemption(any(), any(), any(), any(), anyLong());
            assertThat(find(r.id()).getStatus()).isEqualTo(RedemptionStatus.PENDING);
        }

        @Test
        void notEnoughPointsIsShownAndCannotBeConfirmed() {
            RedemptionCodeResponse r = customerService.create(customerId, venueA, coffeeA.getId());
            balanceByVenue.put(venueA, 60L); // spent elsewhere meanwhile

            StaffRedemptionCodeResponse p = staffService.preview(staffA, venueA, r.code());
            assertThat(p.canConfirm()).isFalse();
            assertThat(p.message()).isEqualTo("Mušterija nema dovoljno poena (ima 60, potrebno 100).");

            assertThatThrownBy(() -> staffService.confirm(staffA, venueA, r.code()))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage("Mušterija nema dovoljno poena (ima 60, potrebno 100).");
            verify(pointsService, never()).debitForRedemption(any(), any(), any(), any(), anyLong());
            assertThat(find(r.id()).getStatus()).isEqualTo(RedemptionStatus.PENDING);
        }

        @Test
        void staffCannotConfirmTheirOwnReward() {
            // staffA2 joined with the same Google account the customer uses
            Customer self = new Customer();
            self.setId(customerId);
            StaffUser me = new StaffUser();
            me.setId(staffA2);
            me.setCustomer(self);
            when(staffRepo.findById(staffA2)).thenReturn(Optional.of(me));
            when(staffRepo.getReferenceById(staffA2)).thenReturn(me);
            RedemptionCodeResponse r = customerService.create(customerId, venueA, coffeeA.getId());

            StaffRedemptionCodeResponse p = staffService.preview(staffA2, venueA, r.code());
            assertThat(p.canConfirm()).isFalse();
            assertThat(p.message()).isEqualTo(RedemptionCodeMessages.OWN_REWARD);
            assertThatThrownBy(() -> staffService.confirm(staffA2, venueA, r.code()))
                    .isInstanceOf(ForbiddenException.class)
                    .hasMessage(RedemptionCodeMessages.OWN_REWARD);
            verify(pointsService, never()).debitForRedemption(any(), any(), any(), any(), anyLong());

            // a colleague can
            assertThat(staffService.confirm(staffA, venueA, r.code()).status()).isEqualTo(RedemptionStatus.APPROVED);
        }

        @Test
        void unknownCodeIsExplained() {
            assertThatThrownBy(() -> staffService.preview(staffA, venueA, "000000"))
                    .isInstanceOf(NotFoundException.class)
                    .hasMessage("Kod ne postoji. Proverite cifre i pokušajte ponovo.");
            assertThatThrownBy(() -> staffService.preview(staffA, venueA, "12345"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Kod mora da ima tačno 6 cifara.");
        }
    }

    // ---------------------------------------------------------------- guessing

    @Nested
    @DisplayName("Pogađanje koda")
    class Guessing {

        @Test
        void afterTooManyWrongCodesTheScannerIsBlockedEvenForARealCode() {
            RedemptionCodeResponse r = customerService.create(customerId, venueA, coffeeA.getId());
            String wrong = r.code().equals("999999") ? "999998" : "999999";

            for (int i = 0; i < 10; i++) {
                assertThatThrownBy(() -> staffService.preview(staffA, venueA, wrong))
                        .isInstanceOf(NotFoundException.class);
            }

            assertThatThrownBy(() -> staffService.preview(staffA, venueA, r.code()))
                    .isInstanceOf(TooManyRequestsException.class)
                    .hasMessageContaining("Previše pogrešnih kodova");
            assertThatThrownBy(() -> staffService.confirm(staffA, venueA, r.code()))
                    .isInstanceOf(TooManyRequestsException.class);
            verify(pointsService, never()).debitForRedemption(any(), any(), any(), any(), anyLong());

            // another staff member of the venue is not blocked by one person's mistakes
            assertThat(staffService.confirm(staffA2, venueA, r.code()).status()).isEqualTo(RedemptionStatus.APPROVED);
        }

        @Test
        void rescanningAUsedOrExpiredCodeIsNotCountedAsAGuess() {
            RedemptionCodeResponse r = customerService.create(customerId, venueA, coffeeA.getId());
            staffService.confirm(staffA, venueA, r.code());
            for (int i = 0; i < 15; i++) {
                assertThatThrownBy(() -> staffService.preview(staffA, venueA, r.code()))
                        .hasMessage("Kod je već iskorišćen.");
            }
            assertThat(redis).isEmpty();
        }

        @Test
        void venueWideLimitStopsPoolingAttemptsAcrossStaffAccounts() {
            redis.put("redeem-code-miss:venue:" + venueA, 30L);
            assertThatThrownBy(() -> staffService.preview(staffA2, venueA, "123456"))
                    .isInstanceOf(TooManyRequestsException.class);
        }

        @Test
        void codesAreRandomSixDigitsNotSequential() {
            RedemptionCodeGenerator gen = new RedemptionCodeGenerator();
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < 200; i++) {
                String c = gen.next();
                assertThat(c).matches("\\d{6}");
                seen.add(c);
            }
            assertThat(seen.size()).isGreaterThan(190);
        }

        @Test
        void activeCodesAreUniqueWithinAVenue() {
            RedemptionCodeGenerator fixed = mock(RedemptionCodeGenerator.class);
            when(fixed.next()).thenReturn("111111", "111111", "222222");
            CustomerRedemptionCodeService svc = new CustomerRedemptionCodeService(
                    mockRewardRepo(), rrRepo, mockCustomerRepo(), mockPointsRepo(), fixed,
                    mock(com.beta.loyalty.repository.venue.VenueRepository.class));
            UUID otherCustomer = UUID.randomUUID();

            String first = svc.create(customerId, venueA, coffeeA.getId()).code();
            String second = svc.create(otherCustomer, venueA, coffeeA.getId()).code();

            assertThat(first).isEqualTo("111111");
            assertThat(second).isEqualTo("222222");
        }
    }

    @Test
    void scannerAcceptsQrTextOrTypedDigits() {
        assertThat(RedemptionCodeGenerator.normalize("LOYAL-RWD:123456")).isEqualTo("123456");
        assertThat(RedemptionCodeGenerator.normalize(" 123 456 ")).isEqualTo("123456");
        assertThat(RedemptionCodeGenerator.normalize("123-456")).isEqualTo("123456");
        assertThatThrownBy(() -> RedemptionCodeGenerator.normalize("LOYAL-RWD:12a456"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ================================================================ helpers

    private RedemptionRequest find(UUID id) {
        return store.stream().filter(rr -> rr.getId().equals(id)).findFirst().orElseThrow();
    }

    private void expire(UUID id) {
        RedemptionRequest rr = find(id);
        rr.setRequestedAt(OffsetDateTime.now().minusMinutes(6));
        rr.setExpiresAt(OffsetDateTime.now().minusMinutes(1));
    }

    private static Venue venue(UUID id, Tenant tenant) {
        Venue v = new Venue();
        v.setId(id);
        v.setTenant(tenant);
        return v;
    }

    private static Reward reward(Venue venue, String name, long cost) {
        Reward r = new Reward();
        r.setId(UUID.randomUUID());
        r.setVenue(venue);
        r.setName(name);
        r.setPointsCost(cost);
        r.setStatus(RewardStatus.ACTIVE);
        return r;
    }

    // Small stand-ins for the "any customer" case in activeCodesAreUniqueWithinAVenue.
    private RewardRepository mockRewardRepo() {
        RewardRepository repo = mock(RewardRepository.class);
        when(repo.findByIdAndVenueId(coffeeA.getId(), venueA)).thenReturn(Optional.of(coffeeA));
        return repo;
    }

    private CustomerRepository mockCustomerRepo() {
        CustomerRepository repo = mock(CustomerRepository.class);
        when(repo.getReferenceById(any())).thenAnswer(inv -> {
            Customer c = new Customer();
            c.setId(inv.getArgument(0));
            return c;
        });
        return repo;
    }

    private PointsAccountRepository mockPointsRepo() {
        PointsAccountRepository repo = mock(PointsAccountRepository.class);
        when(repo.findForUpdate(any(), any())).thenAnswer(inv -> {
            PointsAccount pa = new PointsAccount();
            pa.setCurrentBalance(1_000);
            return Optional.of(pa);
        });
        return repo;
    }

    /** RedemptionRequestRepository over the in-memory list, for the queries the code flow uses. */
    private RedemptionRequestRepository inMemoryRedemptions() {
        RedemptionRequestRepository repo = mock(RedemptionRequestRepository.class);
        Comparator<RedemptionRequest> newest = Comparator.comparing(RedemptionRequest::getRequestedAt).reversed();

        when(repo.save(any())).thenAnswer(inv -> {
            RedemptionRequest rr = inv.getArgument(0);
            if (rr.getId() == null) rr.setId(UUID.randomUUID());
            if (!store.contains(rr)) store.add(rr);
            return rr;
        });
        when(repo.existsByVenue_IdAndCodeAndStatus(any(), any(), any())).thenAnswer(inv -> store.stream().anyMatch(rr ->
                rr.getVenue().getId().equals(inv.getArgument(0)) && inv.getArgument(1).equals(rr.getCode())
                        && rr.getStatus() == inv.getArgument(2)));
        when(repo.existsByCodeAndStatusAndVenue_IdNot(any(), any(), any())).thenAnswer(inv -> store.stream().anyMatch(rr ->
                inv.getArgument(0).equals(rr.getCode()) && rr.getStatus() == inv.getArgument(1)
                        && !rr.getVenue().getId().equals(inv.getArgument(2))));
        when(repo.findFirstByCustomer_IdAndVenue_IdAndCodeIsNotNullOrderByRequestedAtDesc(any(), any())).thenAnswer(inv ->
                store.stream().filter(rr -> rr.getCustomer().getId().equals(inv.getArgument(0))
                                && rr.getVenue().getId().equals(inv.getArgument(1)) && rr.getCode() != null)
                        .sorted(newest).findFirst());
        when(repo.findFirstByVenue_IdAndCodeOrderByRequestedAtDesc(any(), any())).thenAnswer(inv ->
                store.stream().filter(rr -> rr.getVenue().getId().equals(inv.getArgument(0))
                                && inv.getArgument(1).equals(rr.getCode()))
                        .sorted(newest).findFirst());
        when(repo.findPendingByVenueAndCodeForUpdate(any(), any())).thenAnswer(inv ->
                store.stream().filter(rr -> rr.getVenue().getId().equals(inv.getArgument(0))
                                && inv.getArgument(1).equals(rr.getCode()) && rr.getStatus() == RedemptionStatus.PENDING)
                        .findFirst());
        when(repo.findByIdForUpdate(any())).thenAnswer(inv ->
                store.stream().filter(rr -> rr.getId().equals(inv.getArgument(0))).findFirst());
        when(repo.findByIdAndCustomerId(any(), any())).thenAnswer(inv ->
                store.stream().filter(rr -> rr.getId().equals(inv.getArgument(0))
                        && rr.getCustomer().getId().equals(inv.getArgument(1))).findFirst());
        return repo;
    }
}
