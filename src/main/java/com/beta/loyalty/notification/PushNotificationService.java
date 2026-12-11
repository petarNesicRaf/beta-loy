package com.beta.loyalty.notification;

import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.DeviceToken;
import com.beta.loyalty.domain.StaffUser;
import com.beta.loyalty.domain.enums.CustomerStatus;
import com.beta.loyalty.domain.enums.StaffStatus;
import com.beta.loyalty.repository.customer.CustomerRepository;
import com.beta.loyalty.repository.notification.DeviceTokenRepository;
import com.beta.loyalty.repository.staff.StaffUserRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/**
 * Finds a person's devices and sends to them. Called from PushEventListener (after commit, on the
 * push pool); never throws - a notification that fails must not affect anything else.
 */
@Service
@RequiredArgsConstructor
public class PushNotificationService {

    private static final Logger log = LoggerFactory.getLogger(PushNotificationService.class);

    private final DeviceTokenRepository deviceTokenRepository;
    private final CustomerRepository customerRepository;
    private final StaffUserRepository staffUserRepository;
    private final PushSender sender;
    private final PushProperties props;

    /** To a customer account (all their phones). Deleted/disabled accounts get nothing. */
    public void toCustomer(UUID customerId, PushMessage message) {
        try {
            boolean active = customerRepository.findById(customerId)
                    .map(c -> c.getStatus() != CustomerStatus.DISABLED).orElse(false);
            if (!active) return;
            send(tokens(deviceTokenRepository.findAllByCustomer_IdOrderByLastSeenAtDesc(customerId)), message);
        } catch (Exception e) {
            log.warn("Push {} to customer {} failed: {}", message.type(), customerId, e.getMessage());
        }
    }

    /**
     * To a staff profile. Staff who joined with Google/Apple receive it on the phones of that
     * account (they are the same person); password-only accounts on their own devices. Disabled
     * profiles get nothing. data carries staffUserId so the app can switch to that profile.
     */
    public void toStaff(UUID staffUserId, PushMessage message) {
        try {
            StaffUser staff = staffUserRepository.findById(staffUserId).orElse(null);
            if (staff == null || staff.getStatus() != StaffStatus.ACTIVE) return;
            var data = new java.util.LinkedHashMap<>(message.data() == null ? java.util.Map.<String, String>of() : message.data());
            data.put("staffUserId", staffUserId.toString());
            PushMessage withProfile = new PushMessage(message.type(), message.role(), message.title(), message.body(), data);

            Customer person = staff.getCustomer();
            if (person != null) {
                boolean active = customerRepository.findById(person.getId())
                        .map(c -> c.getStatus() != CustomerStatus.DISABLED).orElse(false);
                if (!active) return;
                send(tokens(deviceTokenRepository.findAllByCustomer_IdOrderByLastSeenAtDesc(person.getId())), withProfile);
            } else {
                send(tokens(deviceTokenRepository.findAllByStaffUser_IdOrderByLastSeenAtDesc(staffUserId)), withProfile);
            }
        } catch (Exception e) {
            log.warn("Push {} to staff {} failed: {}", message.type(), staffUserId, e.getMessage());
        }
    }

    private List<String> tokens(List<DeviceToken> devices) {
        return devices.stream().limit(props.maxDevices()).map(DeviceToken::getToken).toList();
    }

    private void send(List<String> tokens, PushMessage message) {
        if (tokens.isEmpty()) return;
        List<String> dead = sender.send(tokens, message);
        if (!dead.isEmpty()) {
            deviceTokenRepository.deleteByTokenIn(dead);
            log.info("Removed {} dead push token(s)", dead.size());
        }
    }
}
