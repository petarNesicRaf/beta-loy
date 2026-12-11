package com.beta.loyalty.notification;

import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.DeviceToken;
import com.beta.loyalty.domain.StaffUser;
import com.beta.loyalty.domain.enums.CustomerStatus;
import com.beta.loyalty.domain.enums.DevicePlatform;
import com.beta.loyalty.domain.enums.StaffStatus;
import com.beta.loyalty.repository.customer.CustomerRepository;
import com.beta.loyalty.repository.notification.DeviceTokenRepository;
import com.beta.loyalty.repository.staff.StaffUserRepository;
import com.beta.loyalty.security.AuthPrincipal;
import com.beta.loyalty.security.UserType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Who gets a push, on which phones, and what happens to dead or moved tokens. */
class PushNotificationTest {

    private final List<DeviceToken> devices = new ArrayList<>();
    private final Map<UUID, Customer> customers = new HashMap<>();
    private final Map<UUID, StaffUser> staff = new HashMap<>();
    private final List<String> sentTo = new ArrayList<>();
    private final List<PushMessage> sent = new ArrayList<>();
    private final List<String> deadTokens = new ArrayList<>();

    private DeviceTokenService devicesService;
    private PushNotificationService push;

    @BeforeEach
    void setUp() {
        DeviceTokenRepository repo = mock(DeviceTokenRepository.class);
        when(repo.findByToken(anyString())).thenAnswer(inv ->
                devices.stream().filter(d -> d.getToken().equals(inv.getArgument(0))).findFirst());
        when(repo.findByTokenForUpdate(anyString())).thenAnswer(inv ->
                devices.stream().filter(d -> d.getToken().equals(inv.getArgument(0))).findFirst());
        when(repo.save(any())).thenAnswer(inv -> {
            DeviceToken d = inv.getArgument(0);
            if (!devices.contains(d)) devices.add(d);
            return d;
        });
        when(repo.findAllByCustomer_IdOrderByLastSeenAtDesc(any())).thenAnswer(inv -> devices.stream()
                .filter(d -> d.getCustomer() != null && d.getCustomer().getId().equals(inv.getArgument(0)))
                .sorted(Comparator.comparing(DeviceToken::getLastSeenAt).reversed()).toList());
        when(repo.findAllByStaffUser_IdOrderByLastSeenAtDesc(any())).thenAnswer(inv -> devices.stream()
                .filter(d -> d.getStaffUser() != null && d.getStaffUser().getId().equals(inv.getArgument(0)))
                .sorted(Comparator.comparing(DeviceToken::getLastSeenAt).reversed()).toList());
        when(repo.deleteByTokenIn(any())).thenAnswer(inv -> {
            Collection<String> t = inv.getArgument(0);
            devices.removeIf(d -> t.contains(d.getToken()));
            return t.size();
        });
        doAnswer(inv -> devices.remove((DeviceToken) inv.getArgument(0))).when(repo).delete(any());
        doAnswer(inv -> devices.removeAll((Collection<?>) inv.getArgument(0))).when(repo).deleteAll(any());

        CustomerRepository customerRepo = mock(CustomerRepository.class);
        when(customerRepo.findById(any())).thenAnswer(inv -> Optional.ofNullable(customers.get((UUID) inv.getArgument(0))));
        when(customerRepo.getReferenceById(any())).thenAnswer(inv -> customers.get((UUID) inv.getArgument(0)));
        StaffUserRepository staffRepo = mock(StaffUserRepository.class);
        when(staffRepo.findById(any())).thenAnswer(inv -> Optional.ofNullable(staff.get((UUID) inv.getArgument(0))));
        when(staffRepo.getReferenceById(any())).thenAnswer(inv -> staff.get((UUID) inv.getArgument(0)));

        PushSender sender = (tokens, message) -> {
            sentTo.addAll(tokens);
            sent.add(message);
            return tokens.stream().filter(deadTokens::contains).toList();
        };
        PushProperties props = new PushProperties(false, null, null, 60, 3);
        devicesService = new DeviceTokenService(repo, customerRepo, staffRepo, props);
        push = new PushNotificationService(repo, customerRepo, staffRepo, sender, props);
    }

    @Test
    void customerGetsItOnEveryPhone() {
        UUID ana = customer();
        devicesService.register(as(ana, UserType.CUSTOMER), "phone-1", DevicePlatform.ANDROID);
        devicesService.register(as(ana, UserType.CUSTOMER), "phone-2", DevicePlatform.IOS);

        push.toCustomer(ana, PushTexts.test());

        assertThat(sentTo).containsExactlyInAnyOrder("phone-1", "phone-2");
        assertThat(sent.get(0).fullData()).containsEntry("type", "TEST").containsEntry("role", "CUSTOMER");
    }

    @Test
    void phoneHandedToSomeoneElseStopsGettingTheFirstPersonsPushes() {
        UUID ana = customer();
        UUID marko = customer();
        devicesService.register(as(ana, UserType.CUSTOMER), "shared-phone", DevicePlatform.ANDROID);
        devicesService.register(as(marko, UserType.CUSTOMER), "shared-phone", DevicePlatform.ANDROID);

        push.toCustomer(ana, PushTexts.test());
        assertThat(sentTo).isEmpty();
        push.toCustomer(marko, PushTexts.test());
        assertThat(sentTo).containsExactly("shared-phone");
        assertThat(devices).hasSize(1);
    }

    @Test
    void staffWhoJoinedWithGoogleGetStaffPushesOnTheirOwnPhone() {
        UUID ana = customer();
        StaffUser s = staffUser(customers.get(ana));
        // registered while in the staff role: still Ana's phone
        devicesService.register(as(s.getId(), UserType.STAFF), "ana-phone", DevicePlatform.IOS);

        push.toStaff(s.getId(), PushMessage.forStaff(PushType.STAFF_JOIN_REQUEST, "t", "b", Map.of()));
        push.toCustomer(ana, PushTexts.test());

        assertThat(sentTo).containsExactly("ana-phone", "ana-phone");
        assertThat(sent.get(0).fullData()).containsEntry("role", "STAFF").containsEntry("staffUserId", s.getId().toString());
    }

    @Test
    void passwordStaffAccountsUseTheirOwnDevicesAndDisabledOnesGetNothing() {
        StaffUser owner = staffUser(null);
        devicesService.register(as(owner.getId(), UserType.STAFF), "owner-tablet", DevicePlatform.ANDROID);

        push.toStaff(owner.getId(), PushTexts.test());
        assertThat(sentTo).containsExactly("owner-tablet");

        owner.setStatus(StaffStatus.DISABLED);
        push.toStaff(owner.getId(), PushTexts.test());
        assertThat(sentTo).hasSize(1);
    }

    @Test
    void deletedAccountGetsNothing() {
        UUID ana = customer();
        devicesService.register(as(ana, UserType.CUSTOMER), "phone", DevicePlatform.ANDROID);
        customers.get(ana).setStatus(CustomerStatus.DISABLED);

        push.toCustomer(ana, PushTexts.test());

        assertThat(sentTo).isEmpty();
    }

    @Test
    void tokensFcmCallsDeadAreRemoved() {
        UUID ana = customer();
        devicesService.register(as(ana, UserType.CUSTOMER), "uninstalled", DevicePlatform.ANDROID);
        devicesService.register(as(ana, UserType.CUSTOMER), "alive", DevicePlatform.IOS);
        deadTokens.add("uninstalled");

        push.toCustomer(ana, PushTexts.test());

        assertThat(devices).extracting(DeviceToken::getToken).containsExactly("alive");
    }

    @Test
    void onlyTheNewestFewPhonesAreKept() {
        UUID ana = customer();
        for (int i = 1; i <= 5; i++) {
            final int n = i;
            devicesService.register(as(ana, UserType.CUSTOMER), "phone-" + i, DevicePlatform.ANDROID);
            devices.stream().filter(d -> d.getToken().equals("phone-" + n)).findFirst()
                    .ifPresent(d -> d.setLastSeenAt(OffsetDateTime.now().minusMinutes(10 - n))); // older = seen earlier
        }
        assertThat(devices).extracting(DeviceToken::getToken).containsExactlyInAnyOrder("phone-3", "phone-4", "phone-5");
    }

    @Test
    void unregisterRemovesOnlyYourOwnToken() {
        UUID ana = customer();
        UUID marko = customer();
        devicesService.register(as(ana, UserType.CUSTOMER), "ana-phone", DevicePlatform.ANDROID);

        devicesService.unregister(as(marko, UserType.CUSTOMER), "ana-phone");
        assertThat(devices).hasSize(1);
        devicesService.unregister(as(ana, UserType.CUSTOMER), "ana-phone");
        assertThat(devices).isEmpty();
    }

    @Test
    void textsAreInSerbianWithIdsForTheApp() {
        UUID id = UUID.randomUUID();
        PushMessage m = PushTexts.redemptionDecided(new PushEvents.RedemptionDecided(
                UUID.randomUUID(), id, UUID.randomUUID(), "Docker Dorćol", "Kafa", true, null));

        assertThat(m.title()).isEqualTo("Nagrada je potvrđena");
        assertThat(m.body()).contains("Kafa", "Docker Dorćol");
        assertThat(m.fullData()).containsEntry("type", "REDEMPTION_APPROVED").containsEntry("redemptionId", id.toString());
    }

    // ---------------------------------------------------------------- helpers

    private UUID customer() {
        Customer c = new Customer();
        c.setId(UUID.randomUUID());
        c.setStatus(CustomerStatus.ACTIVE);
        customers.put(c.getId(), c);
        return c.getId();
    }

    private StaffUser staffUser(Customer linked) {
        StaffUser s = new StaffUser();
        s.setId(UUID.randomUUID());
        s.setStatus(StaffStatus.ACTIVE);
        s.setCustomer(linked);
        staff.put(s.getId(), s);
        return s;
    }

    private static AuthPrincipal as(UUID id, UserType type) {
        return new AuthPrincipal(id, type, null, null);
    }
}
