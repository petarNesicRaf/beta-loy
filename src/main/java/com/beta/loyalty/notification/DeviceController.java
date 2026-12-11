package com.beta.loyalty.notification;

import com.beta.loyalty.domain.enums.DevicePlatform;
import com.beta.loyalty.security.AuthPrincipal;
import com.beta.loyalty.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

// Any signed-in user (customer, staff, owner) - falls under anyRequest().authenticated().
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/devices")
@Tag(name = "Push devices", description = "FCM token ovog telefona, za push obaveštenja")
public class DeviceController {

    private final DeviceTokenService deviceTokenService;
    private final PushNotificationService pushNotificationService;

    public record RegisterDeviceRequest(@NotBlank @Size(max = 512) String token, @NotNull DevicePlatform platform) {}

    public record UnregisterDeviceRequest(@NotBlank @Size(max = 512) String token) {}

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Prijavi FCM token telefona",
            description = "Posle svake prijave, pri svakom pokretanju aplikacije i kad FCM promeni token.")
    public void register(@Valid @RequestBody RegisterDeviceRequest req) {
        deviceTokenService.register(CurrentUser.requirePrincipal(), req.token().trim(), req.platform());
    }

    @PostMapping("/unregister")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Odjavi token (pri odjavi korisnika)")
    public void unregister(@Valid @RequestBody UnregisterDeviceRequest req) {
        deviceTokenService.unregister(CurrentUser.requirePrincipal(), req.token().trim());
    }

    @PostMapping("/test")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Pošalji probno obaveštenje sebi (svim svojim telefonima)")
    public void test() {
        AuthPrincipal p = CurrentUser.requirePrincipal();
        if (p.userType() == com.beta.loyalty.security.UserType.CUSTOMER) {
            pushNotificationService.toCustomer(p.userId(), PushTexts.test());
        } else {
            pushNotificationService.toStaff(p.userId(), PushTexts.test());
        }
    }
}
