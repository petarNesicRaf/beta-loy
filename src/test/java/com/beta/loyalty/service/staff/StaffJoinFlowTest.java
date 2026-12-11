package com.beta.loyalty.service.staff;

import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.Role;
import com.beta.loyalty.domain.StaffJoinRequest;
import com.beta.loyalty.domain.StaffUser;
import com.beta.loyalty.domain.Tenant;
import com.beta.loyalty.domain.Venue;
import com.beta.loyalty.domain.VenueStaffAssignment;
import com.beta.loyalty.domain.enums.StaffJoinRequestStatus;
import com.beta.loyalty.domain.enums.StaffStatus;
import com.beta.loyalty.domain.enums.VenueStatus;
import com.beta.loyalty.dto.staff.StaffJoinRequestResponse;
import com.beta.loyalty.dto.venue.VenueJoinCodeResponse;
import com.beta.loyalty.exception.ConflictException;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.exception.TooManyRequestsException;
import com.beta.loyalty.repository.customer.CustomerRepository;
import com.beta.loyalty.repository.staff.RoleRepository;
import com.beta.loyalty.repository.staff.StaffJoinRequestRepository;
import com.beta.loyalty.repository.staff.StaffUserRepository;
import com.beta.loyalty.repository.venue.VenueRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import com.beta.loyalty.security.ratelimit.RedisCounter;
import com.beta.loyalty.service.auth.RefreshTokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * "Radim u lokalu": a person sends the venue's join code, the owner approves, a STAFF profile linked
 * to the person's Google/Apple account appears. In-memory stand-ins for the repositories and Redis.
 */
class StaffJoinFlowTest {

    private final Tenant tenant = new Tenant();
    private final Tenant otherTenant = new Tenant();
    private Venue dorcol;
    private Venue nbg;
    private Venue foreign;
    private final UUID ownerId = UUID.randomUUID();

    private final Map<UUID, Customer> customers = new HashMap<>();
    private final List<StaffJoinRequest> requests = new ArrayList<>();
    private final List<StaffUser> staff = new ArrayList<>();
    private final List<VenueStaffAssignment> assignments = new ArrayList<>();
    private final Map<String, Long> redis = new HashMap<>();

    private StaffJoinService service;
    private RefreshTokenService refreshTokens;
    private final List<UUID> locksTaken = new ArrayList<>();
    private final List<Object> published = new ArrayList<>();
    private VenueJoinCodeService codes;

    @BeforeEach
    void setUp() {
        tenant.setId(UUID.randomUUID());
        otherTenant.setId(UUID.randomUUID());
        dorcol = venue("Docker Dorćol", "DOCKER-AAA222", tenant);
        nbg = venue("Docker NBG", "DOCKER-BBB333", tenant);
        foreign = venue("Saint Stadion", "SAINT-CCC444", otherTenant);

        VenueRepository venueRepo = mock(VenueRepository.class);
        List<Venue> venues = List.of(dorcol, nbg, foreign);
        when(venueRepo.findByJoinCode(anyString())).thenAnswer(inv ->
                venues.stream().filter(v -> inv.getArgument(0).equals(v.getJoinCode())).findFirst());
        when(venueRepo.existsByJoinCode(anyString())).thenAnswer(inv ->
                venues.stream().anyMatch(v -> inv.getArgument(0).equals(v.getJoinCode())));
        when(venueRepo.findByIdAndTenantIdForUpdate(any(), any())).thenAnswer(inv -> venues.stream()
                .filter(v -> v.getId().equals(inv.getArgument(0)) && v.getTenant().getId().equals(inv.getArgument(1)))
                .findFirst());

        CustomerRepository customerRepo = mock(CustomerRepository.class);
        when(customerRepo.getReferenceById(any())).thenAnswer(inv -> customers.get((UUID) inv.getArgument(0)));
        when(customerRepo.findByIdForUpdate(any())).thenAnswer(inv -> {
            locksTaken.add(inv.getArgument(0));
            return Optional.ofNullable(customers.get((UUID) inv.getArgument(0)));
        });

        StaffJoinRequestRepository reqRepo = mock(StaffJoinRequestRepository.class);
        when(reqRepo.save(any())).thenAnswer(inv -> {
            StaffJoinRequest r = inv.getArgument(0);
            if (r.getId() == null) r.setId(UUID.randomUUID());
            if (!requests.contains(r)) requests.add(r);
            return r;
        });
        when(reqRepo.findFirstByCustomer_IdAndVenue_IdAndStatus(any(), any(), any())).thenAnswer(inv -> requests.stream()
                .filter(r -> r.getCustomer().getId().equals(inv.getArgument(0))
                        && r.getVenue().getId().equals(inv.getArgument(1)) && r.getStatus() == inv.getArgument(2))
                .findFirst());
        when(reqRepo.countByVenue_IdAndStatus(any(), any())).thenAnswer(inv -> requests.stream()
                .filter(r -> r.getVenue().getId().equals(inv.getArgument(0)) && r.getStatus() == inv.getArgument(1))
                .count());
        when(reqRepo.findCustomerIdById(any())).thenAnswer(inv -> requests.stream()
                .filter(r -> r.getId().equals(inv.getArgument(0))).findFirst().map(r -> r.getCustomer().getId()));
        when(reqRepo.findByIdForUpdate(any())).thenAnswer(inv ->
                requests.stream().filter(r -> r.getId().equals(inv.getArgument(0))).findFirst());
        when(reqRepo.findByVenue_Tenant_Id(any(), any())).thenAnswer(inv -> page(requests.stream()
                .filter(r -> r.getVenue().getTenant().getId().equals(inv.getArgument(0))).toList()));
        when(reqRepo.findByVenue_Tenant_IdAndVenue_Id(any(), any(), any())).thenAnswer(inv -> page(requests.stream()
                .filter(r -> r.getVenue().getTenant().getId().equals(inv.getArgument(0))
                        && r.getVenue().getId().equals(inv.getArgument(1))).toList()));
        when(reqRepo.findByVenue_Tenant_IdAndStatus(any(), any(), any())).thenAnswer(inv -> page(requests.stream()
                .filter(r -> r.getVenue().getTenant().getId().equals(inv.getArgument(0))
                        && r.getStatus() == inv.getArgument(1)).toList()));
        when(reqRepo.findTop20ByCustomer_IdOrderByRequestedAtDesc(any())).thenAnswer(inv -> requests.stream()
                .filter(r -> r.getCustomer().getId().equals(inv.getArgument(0))).toList());
        when(reqRepo.findAllByCustomer_IdAndStatus(any(), any())).thenAnswer(inv -> requests.stream()
                .filter(r -> r.getCustomer().getId().equals(inv.getArgument(0)) && r.getStatus() == inv.getArgument(1))
                .toList());

        StaffUserRepository staffRepo = mock(StaffUserRepository.class);
        when(staffRepo.save(any())).thenAnswer(inv -> {
            StaffUser s = inv.getArgument(0);
            if (s.getId() == null) s.setId(UUID.randomUUID());
            if (!staff.contains(s)) staff.add(s);
            return s;
        });
        when(staffRepo.findByTenant_IdAndCustomer_Id(any(), any())).thenAnswer(inv -> staff.stream()
                .filter(s -> s.getTenant().getId().equals(inv.getArgument(0)) && s.getCustomer() != null
                        && s.getCustomer().getId().equals(inv.getArgument(1)))
                .findFirst());
        when(staffRepo.findAllByCustomer_Id(any())).thenAnswer(inv -> staff.stream()
                .filter(s -> s.getCustomer() != null && s.getCustomer().getId().equals(inv.getArgument(0))).toList());
        when(staffRepo.getReferenceById(any())).thenAnswer(inv -> {
            StaffUser s = new StaffUser();
            s.setId(inv.getArgument(0));
            return s;
        });

        VenueStaffAssignmentRepository assignRepo = mock(VenueStaffAssignmentRepository.class);
        when(assignRepo.save(any())).thenAnswer(inv -> {
            VenueStaffAssignment a = inv.getArgument(0);
            if (!assignments.contains(a)) assignments.add(a);
            return a;
        });
        when(assignRepo.findAllByStaffUserIdAndActiveTrue(any())).thenAnswer(inv -> assignments.stream()
                .filter(a -> a.isActive() && a.getStaffUser().getId().equals(inv.getArgument(0))).toList());
        when(assignRepo.findByVenueIdAndStaffUserId(any(), any())).thenAnswer(inv -> assignments.stream()
                .filter(a -> a.getVenue().getId().equals(inv.getArgument(0))
                        && a.getStaffUser().getId().equals(inv.getArgument(1)))
                .findFirst());

        RoleRepository roleRepo = mock(RoleRepository.class);
        when(roleRepo.findByTenantAndName(any(), any())).thenAnswer(inv -> {
            Role r = new Role();
            r.setTenant(inv.getArgument(0));
            r.setName(inv.getArgument(1));
            return Optional.of(r);
        });

        RedisCounter counter = mock(RedisCounter.class);
        when(counter.get(anyString())).thenAnswer(inv -> redis.getOrDefault((String) inv.getArgument(0), 0L));
        when(counter.increment(anyString(), anyLong())).thenAnswer(inv -> redis.merge(inv.getArgument(0), 1L, Long::sum));

        refreshTokens = mock(RefreshTokenService.class);
        service = new StaffJoinService(reqRepo, venueRepo, customerRepo, staffRepo, assignRepo, roleRepo, counter,
                refreshTokens, published::add);
        codes = new VenueJoinCodeService(venueRepo);
    }

    @Nested
    class PersonSendsCode {

        @Test
        void validCodeMakesAPendingRequestAndSendingAgainReturnsTheSameOne() {
            UUID marko = person("Marko Marković");

            StaffJoinRequestResponse r = service.request(marko, " docker-aaa222 ");
            StaffJoinRequestResponse again = service.request(marko, "DOCKER-AAA222");

            assertThat(r.status()).isEqualTo(StaffJoinRequestStatus.PENDING);
            assertThat(r.venueName()).isEqualTo("Docker Dorćol");
            assertThat(r.message()).contains("Čeka se odobrenje");
            assertThat(again.id()).isEqualTo(r.id());
            assertThat(requests).hasSize(1);
        }

        @Test
        void unknownCodeIsRefusedAndGuessingGetsBlocked() {
            UUID marko = person("Marko");
            for (int i = 0; i < 10; i++) {
                assertThatThrownBy(() -> service.request(marko, "DOCKER-ZZZZZZ"))
                        .isInstanceOf(NotFoundException.class)
                        .hasMessage(StaffJoinMessages.CODE_NOT_FOUND);
            }
            assertThatThrownBy(() -> service.request(marko, "DOCKER-AAA222"))
                    .isInstanceOf(TooManyRequestsException.class);
        }

        @Test
        void inactiveVenueIsRefused() {
            dorcol.setStatus(VenueStatus.INACTIVE);
            assertThatThrownBy(() -> service.request(person("Marko"), "DOCKER-AAA222"))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage(StaffJoinMessages.VENUE_INACTIVE);
        }

        @Test
        void tooManyPendingRequestsAtOneVenueAreRefused() {
            for (int i = 0; i < StaffJoinService.MAX_PENDING_PER_VENUE; i++) {
                service.request(person("P" + i), "DOCKER-AAA222");
            }
            assertThatThrownBy(() -> service.request(person("One too many"), "DOCKER-AAA222"))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage(StaffJoinMessages.TOO_MANY_PENDING);
        }

        @Test
        void personCanCancelOnlyTheirOwnPendingRequest() {
            UUID marko = person("Marko");
            StaffJoinRequestResponse r = service.request(marko, "DOCKER-AAA222");

            assertThatThrownBy(() -> service.cancel(person("Someone else"), r.id()))
                    .isInstanceOf(NotFoundException.class);
            assertThat(service.cancel(marko, r.id()).status()).isEqualTo(StaffJoinRequestStatus.CANCELLED);
            assertThatThrownBy(() -> service.approve(ownerId, tenant.getId(), r.id()))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage(StaffJoinMessages.NOT_PENDING);
        }
    }

    @Nested
    class OwnerDecides {

        @Test
        void approvalCreatesAStaffProfileLinkedToTheGoogleAccount() {
            UUID marko = person("Marko Marković");
            StaffJoinRequestResponse r = service.request(marko, "DOCKER-AAA222");

            StaffJoinRequestResponse approved = service.approve(ownerId, tenant.getId(), r.id());

            assertThat(approved.status()).isEqualTo(StaffJoinRequestStatus.APPROVED);
            assertThat(staff).hasSize(1);
            StaffUser s = staff.get(0);
            assertThat(s.getCustomer().getId()).isEqualTo(marko);
            assertThat(s.getDisplayName()).isNull();              // never copied ...
            assertThat(s.nameToShow()).isEqualTo("Marko Marković"); // ... read through the account
            assertThat(s.emailToShow()).isEqualTo("marko_marković@gmail.com");
            assertThat(s.getEmail()).isNull();          // no password login for this profile
            assertThat(s.getPasswordHash()).isNull();
            assertThat(s.getTenant()).isSameAs(tenant);
            assertThat(s.getRoles()).extracting(Role::getName).containsExactly("STAFF");
            assertThat(assignments).singleElement()
                    .satisfies(a -> {
                        assertThat(a.getVenue()).isSameAs(dorcol);
                        assertThat(a.isActive()).isTrue();
                    });
            StaffJoinRequest stored = requests.get(0);
            assertThat(stored.getDecidedBy().getId()).isEqualTo(ownerId);
            assertThat(stored.getStaffUser()).isSameAs(s);
        }

        @Test
        void aRequestIsDecidedOnlyOnce() {
            StaffJoinRequestResponse r = service.request(person("Marko"), "DOCKER-AAA222");
            service.approve(ownerId, tenant.getId(), r.id());

            assertThatThrownBy(() -> service.approve(ownerId, tenant.getId(), r.id()))
                    .isInstanceOf(ConflictException.class);
            assertThatThrownBy(() -> service.reject(ownerId, tenant.getId(), r.id()))
                    .isInstanceOf(ConflictException.class);
            assertThat(staff).hasSize(1);
        }

        @Test
        void rejectionCreatesNothing() {
            StaffJoinRequestResponse r = service.request(person("Marko"), "DOCKER-AAA222");

            assertThat(service.reject(ownerId, tenant.getId(), r.id()).status()).isEqualTo(StaffJoinRequestStatus.REJECTED);
            assertThat(staff).isEmpty();
        }

        @Test
        void anOwnerOfAnotherBusinessCannotSeeOrDecideTheRequest() {
            StaffJoinRequestResponse r = service.request(person("Marko"), "DOCKER-AAA222");

            assertThat(service.listForOwner(otherTenant.getId(), null, null, ALL).getContent()).isEmpty();
            assertThatThrownBy(() -> service.approve(ownerId, otherTenant.getId(), r.id()))
                    .isInstanceOf(NotFoundException.class);
        }

        @Test
        void ownerListFiltersByVenueAndStatus() {
            service.request(person("A"), "DOCKER-AAA222");
            StaffJoinRequestResponse b = service.request(person("B"), "DOCKER-BBB333");
            service.reject(ownerId, tenant.getId(), b.id());

            assertThat(service.listForOwner(tenant.getId(), null, null, ALL).getContent()).hasSize(2);
            assertThat(service.listForOwner(tenant.getId(), dorcol.getId(), null, ALL).getContent()).hasSize(1);
            assertThat(service.listForOwner(tenant.getId(), null, StaffJoinRequestStatus.PENDING, ALL).getContent())
                    .singleElement().extracting(StaffJoinRequestResponse::name).isEqualTo("A");
        }
    }

    @Nested
    class OneVenuePerBusiness {

        @Test
        void someoneAlreadyWorkingHereCannotAskAgain() {
            UUID marko = person("Marko");
            service.approve(ownerId, tenant.getId(), service.request(marko, "DOCKER-AAA222").id());

            assertThatThrownBy(() -> service.request(marko, "DOCKER-AAA222"))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage(StaffJoinMessages.ALREADY_STAFF_HERE);
        }

        @Test
        void secondVenueOfTheSameBusinessIsRefused() {
            UUID marko = person("Marko");
            service.approve(ownerId, tenant.getId(), service.request(marko, "DOCKER-AAA222").id());

            assertThatThrownBy(() -> service.request(marko, "DOCKER-BBB333"))
                    .isInstanceOf(ConflictException.class)
                    .hasMessageContaining("Docker Dorćol");
        }

        @Test
        void anotherBusinessIsFine() {
            UUID marko = person("Marko");
            service.approve(ownerId, tenant.getId(), service.request(marko, "DOCKER-AAA222").id());

            StaffJoinRequestResponse r = service.request(marko, "SAINT-CCC444");
            service.approve(UUID.randomUUID(), otherTenant.getId(), r.id());

            assertThat(staff).hasSize(2).extracting(s -> s.getTenant()).containsExactlyInAnyOrder(tenant, otherTenant);
        }

        @Test
        void reHiringSomeoneDisabledReusesTheirProfile() {
            UUID marko = person("Marko");
            service.approve(ownerId, tenant.getId(), service.request(marko, "DOCKER-AAA222").id());
            StaffUser s = staff.get(0);
            s.setStatus(StaffStatus.DISABLED); // owner let them go

            service.approve(ownerId, tenant.getId(), service.request(marko, "DOCKER-BBB333").id());

            assertThat(staff).hasSize(1);
            assertThat(s.getStatus()).isEqualTo(StaffStatus.ACTIVE);
            assertThat(assignments.stream().filter(VenueStaffAssignment::isActive))
                    .singleElement().extracting(VenueStaffAssignment::getVenue).isSameAs(nbg);
        }
    }

    @Nested
    class JoinCode {

        @Test
        void codeIsCreatedOnceThenStaysUntilRegenerated() {
            Venue fresh = venue("Kafana Đerdap", null, tenant);
            VenueRepository repo = mock(VenueRepository.class);
            when(repo.findByIdAndTenantIdForUpdate(fresh.getId(), tenant.getId())).thenReturn(Optional.of(fresh));
            VenueJoinCodeService svc = new VenueJoinCodeService(repo);

            VenueJoinCodeResponse first = svc.get(tenant.getId(), fresh.getId());
            VenueJoinCodeResponse again = svc.get(tenant.getId(), fresh.getId());
            VenueJoinCodeResponse renewed = svc.regenerate(tenant.getId(), fresh.getId());

            assertThat(first.joinCode()).matches("KAFANA-[A-HJ-NP-Z2-9]{6}");
            assertThat(again.joinCode()).isEqualTo(first.joinCode());
            assertThat(renewed.joinCode()).isNotEqualTo(first.joinCode());
        }

        @Test
        void prefixIsReadableAscii() {
            assertThat(VenueJoinCodeService.prefixOf("Docker Dorćol")).isEqualTo("DOCKER");
            assertThat(VenueJoinCodeService.prefixOf("Đački kutak")).isEqualTo("DJACKI");
            assertThat(VenueJoinCodeService.prefixOf("Šećerlemaaaaa bar")).isEqualTo("SECERLEM");
            assertThat(VenueJoinCodeService.prefixOf("  ")).isEqualTo("LOKAL");
        }

        @Test
        void otherBusinessCannotReadTheCode() {
            assertThatThrownBy(() -> codes.get(otherTenant.getId(), dorcol.getId()))
                    .isInstanceOf(NotFoundException.class);
        }
    }

    @Nested
    class Notifications {

        @Test
        void ownersAreToldAboutANewRequestAndThePersonAboutTheDecision() {
            UUID marko = person("Marko");
            StaffJoinRequestResponse r = service.request(marko, "DOCKER-AAA222");
            service.request(marko, "DOCKER-AAA222"); // same request again: no second push
            service.approve(ownerId, tenant.getId(), r.id());

            assertThat(published).hasSize(2);
            var asked = (com.beta.loyalty.notification.PushEvents.StaffJoinRequested) published.get(0);
            assertThat(asked.tenantId()).isEqualTo(tenant.getId());
            assertThat(asked.personName()).isEqualTo("Marko");
            var decided = (com.beta.loyalty.notification.PushEvents.StaffJoinDecided) published.get(1);
            assertThat(decided.customerId()).isEqualTo(marko);
            assertThat(decided.approved()).isTrue();
            assertThat(decided.staffUserId()).isEqualTo(staff.get(0).getId());
        }
    }

    @Nested
    class ReviewFixes {

        @Test
        void reHireComesBackAsPlainStaffNotOwner() {
            UUID marko = person("Marko");
            service.approve(ownerId, tenant.getId(), service.request(marko, "DOCKER-AAA222").id());
            StaffUser s = staff.get(0);
            Role ownerRole = new Role();
            ownerRole.setName("OWNER");
            s.getRoles().add(ownerRole);          // owner promoted them ...
            s.setStatus(StaffStatus.DISABLED);    // ... then let them go

            service.approve(ownerId, tenant.getId(), service.request(marko, "DOCKER-AAA222").id());

            assertThat(s.getRoles()).extracting(Role::getName).containsExactly("STAFF");
        }

        @Test
        void activeOwnerCannotBeDemotedByAStaffRequest() {
            UUID marko = person("Marko");
            service.approve(ownerId, tenant.getId(), service.request(marko, "DOCKER-AAA222").id());
            StaffUser s = staff.get(0);
            Role ownerRole = new Role();
            ownerRole.setName("OWNER");
            s.getRoles().add(ownerRole);
            assignments.forEach(a -> a.setActive(false)); // owners have no venue

            assertThatThrownBy(() -> service.request(marko, "DOCKER-BBB333"))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage(StaffJoinMessages.ALREADY_OWNER);
        }

        @Test
        void sendingAndApprovingLockThePerson() {
            UUID marko = person("Marko");
            StaffJoinRequestResponse r = service.request(marko, "DOCKER-AAA222");
            service.approve(ownerId, tenant.getId(), r.id());

            assertThat(locksTaken).containsExactly(marko, marko);
        }

        @Test
        void approvingOneRequestClosesThePersonsOtherRequestsInThatBusiness() {
            UUID marko = person("Marko");
            StaffJoinRequestResponse a = service.request(marko, "DOCKER-AAA222");
            StaffJoinRequestResponse b = service.request(marko, "DOCKER-BBB333");
            StaffJoinRequestResponse other = service.request(marko, "SAINT-CCC444");

            service.approve(ownerId, tenant.getId(), a.id());

            assertThat(statusOf(b.id())).isEqualTo(StaffJoinRequestStatus.CANCELLED);
            assertThat(statusOf(other.id())).isEqualTo(StaffJoinRequestStatus.PENDING); // other business
        }

        @Test
        void secondApprovalForAnotherVenueOfTheSameBusinessIsRefused() {
            // Both were pending; after the first approval (and its lock) the second sees the profile.
            UUID marko = person("Marko");
            StaffJoinRequestResponse a = service.request(marko, "DOCKER-AAA222");
            StaffJoinRequestResponse b = service.request(marko, "DOCKER-BBB333");
            service.approve(ownerId, tenant.getId(), a.id());
            requests.stream().filter(r -> r.getId().equals(b.id())).findFirst().orElseThrow()
                    .setStatus(StaffJoinRequestStatus.PENDING); // as if read before the cancel

            assertThatThrownBy(() -> service.approve(ownerId, tenant.getId(), b.id()))
                    .isInstanceOf(ConflictException.class);
            assertThat(staff).hasSize(1);
            assertThat(assignments.stream().filter(VenueStaffAssignment::isActive)).hasSize(1);
        }

        @Test
        void deactivatedVenueCannotBeApproved() {
            StaffJoinRequestResponse r = service.request(person("Marko"), "DOCKER-AAA222");
            dorcol.setStatus(VenueStatus.INACTIVE);

            assertThatThrownBy(() -> service.approve(ownerId, tenant.getId(), r.id()))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage(StaffJoinMessages.VENUE_INACTIVE);
            assertThat(staff).isEmpty();
        }

        @Test
        void deletingTheAccountEndsEveryStaffProfileAndHidesTheName() {
            UUID marko = person("Marko Marković");
            service.approve(ownerId, tenant.getId(), service.request(marko, "DOCKER-AAA222").id());
            StaffJoinRequestResponse pending = service.request(marko, "SAINT-CCC444");
            StaffUser s = staff.get(0);
            s.setDisplayName("stara kopija imena");

            service.endAllForPerson(marko);
            customers.get(marko).setStatus(com.beta.loyalty.domain.enums.CustomerStatus.DISABLED);

            assertThat(s.getStatus()).isEqualTo(StaffStatus.DISABLED);
            assertThat(s.getDisplayName()).isNull();
            assertThat(s.nameToShow()).isNull();
            assertThat(s.emailToShow()).isNull();
            assertThat(assignments).noneMatch(VenueStaffAssignment::isActive);
            org.mockito.Mockito.verify(refreshTokens).revokeAll(s.getId());
            assertThat(statusOf(pending.id())).isEqualTo(StaffJoinRequestStatus.CANCELLED);
        }

        @Test
        void codeMatchesHoweverTheDashIsTyped() {
            for (String typed : List.of("DOCKER AAA222", "docker-aaa222", "dockeraaa222", "DOCKER\u2013AAA222", " Docker _ AAA222 ")) {
                StaffJoinRequestResponse r = service.request(person("P " + typed), typed);
                assertThat(r.venueName()).as(typed).isEqualTo("Docker Dorćol");
            }
            assertThat(redis.keySet()).noneMatch(k -> k.startsWith("staff-join-miss")); // none counted as a wrong code
        }

        @Test
        void sendCancelLoopsAreLimited() {
            UUID marko = person("Marko");
            for (int i = 0; i < StaffJoinService.MAX_NEW_REQUESTS; i++) {
                service.cancel(marko, service.request(marko, "DOCKER-AAA222").id());
            }
            assertThatThrownBy(() -> service.request(marko, "DOCKER-AAA222"))
                    .isInstanceOf(TooManyRequestsException.class);
        }
    }

    // ---------------------------------------------------------------- helpers

    private static final org.springframework.data.domain.Pageable ALL =
            org.springframework.data.domain.PageRequest.of(0, 50);

    private static org.springframework.data.domain.Page<StaffJoinRequest> page(List<StaffJoinRequest> list) {
        return new org.springframework.data.domain.PageImpl<>(list);
    }

    private StaffJoinRequestStatus statusOf(UUID requestId) {
        return requests.stream().filter(r -> r.getId().equals(requestId)).findFirst().orElseThrow().getStatus();
    }

    private UUID person(String name) {
        Customer c = new Customer();
        c.setId(UUID.randomUUID());
        c.setDisplayName(name);
        c.setUsername(name.toLowerCase().replace(' ', '_'));
        c.setEmail(c.getUsername() + "@gmail.com");
        customers.put(c.getId(), c);
        return c.getId();
    }

    private static Venue venue(String name, String code, Tenant tenant) {
        Venue v = new Venue();
        v.setId(UUID.randomUUID());
        v.setName(name);
        v.setJoinCode(code);
        v.setTenant(tenant);
        v.setStatus(VenueStatus.ACTIVE);
        return v;
    }
}
