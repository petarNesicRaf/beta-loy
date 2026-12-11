package com.beta.loyalty.notification;

import com.beta.loyalty.domain.DeviceToken;
import com.beta.loyalty.domain.StaffUser;
import com.beta.loyalty.domain.enums.DevicePlatform;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.repository.customer.CustomerRepository;
import com.beta.loyalty.repository.notification.DeviceTokenRepository;
import com.beta.loyalty.repository.staff.StaffUserRepository;
import com.beta.loyalty.security.AuthPrincipal;
import com.beta.loyalty.security.UserType;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The app registers its FCM token after every sign-in, on every start and whenever FCM rotates it;
 * it unregisters it on sign-out. A token belongs to the person signed in on that phone right now:
 * registering a token another person had moves it (shared/handed-over phone).
 */
@Service
@RequiredArgsConstructor
public class DeviceTokenService {

    private static final Logger log = LoggerFactory.getLogger(DeviceTokenService.class);

    private final DeviceTokenRepository deviceTokenRepository;
    private final CustomerRepository customerRepository;
    private final StaffUserRepository staffUserRepository;
    private final PushProperties props;

    @Transactional
    public void register(AuthPrincipal principal, String token, DevicePlatform platform) {
        Owner owner = ownerOf(principal);
        deviceTokenRepository.insertIfAbsent(token, platform.name());
        DeviceToken d = deviceTokenRepository.findByTokenForUpdate(token).orElseGet(DeviceToken::new);
        d.setToken(token);
        d.setPlatform(platform);
        d.setCustomer(owner.customerId() == null ? null : customerRepository.getReferenceById(owner.customerId()));
        d.setStaffUser(owner.staffUserId() == null ? null : staffUserRepository.getReferenceById(owner.staffUserId()));
        d.setLastSeenAt(OffsetDateTime.now());
        deviceTokenRepository.save(d);

        // Keep the newest few per person; old phones that never unregistered fall off.
        List<DeviceToken> all = owner.customerId() != null
                ? deviceTokenRepository.findAllByCustomer_IdOrderByLastSeenAtDesc(owner.customerId())
                : deviceTokenRepository.findAllByStaffUser_IdOrderByLastSeenAtDesc(owner.staffUserId());
        if (all.size() > props.maxDevices()) {
            deviceTokenRepository.deleteAll(all.subList(props.maxDevices(), all.size()));
        }
    }

    /** Sign-out: this phone stops getting this person's notifications. Others' tokens are untouched. */
    @Transactional
    public void unregister(AuthPrincipal principal, String token) {
        Owner owner = ownerOf(principal);
        deviceTokenRepository.findByToken(token)
                .filter(d -> owner.matches(d))
                .ifPresent(deviceTokenRepository::delete);
    }

    // Customer token → the customer. Staff token → the person behind it if they joined with
    // Google/Apple (so one phone has one owner whatever role is active), else the staff profile.
    private Owner ownerOf(AuthPrincipal p) {
        if (p.userType() == UserType.CUSTOMER) return new Owner(p.userId(), null);
        StaffUser staff = staffUserRepository.findById(p.userId())
                .orElseThrow(() -> new NotFoundException("Account not found"));
        return staff.getCustomer() != null ? new Owner(staff.getCustomer().getId(), null) : new Owner(null, staff.getId());
    }

    private record Owner(UUID customerId, UUID staffUserId) {
        boolean matches(DeviceToken d) {
            UUID c = d.getCustomer() == null ? null : d.getCustomer().getId();
            UUID s = d.getStaffUser() == null ? null : d.getStaffUser().getId();
            return Objects.equals(c, customerId) && Objects.equals(s, staffUserId);
        }
    }

    /** Tokens the app hasn't re-registered for a long time are almost certainly dead. */
    @Scheduled(cron = "${app.push.stale-token-cron:0 30 4 * * *}")
    public void dropStaleTokens() {
        try {
            int n = deviceTokenRepository.deleteNotSeenSince(OffsetDateTime.now().minusDays(props.staleDays()));
            if (n > 0) log.info("Dropped {} stale push token(s)", n);
        } catch (Exception e) {
            log.warn("Stale push token cleanup failed: {}", e.getMessage());
        }
    }
}
