package com.beta.loyalty.dev;

import com.beta.loyalty.dto.auth.TokenResponse;
import com.beta.loyalty.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

// TEST ONLY - does not exist (404) unless app.dev.staff-shortcut-enabled=true; never under prod.
// Under /api/v1/customer/**, so it needs a customer token (sign in with Google/Apple first).
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/customer/dev/staff")
@ConditionalOnProperty(name = "app.dev.staff-shortcut-enabled", havingValue = "true")
@Tag(name = "DEV: staff shortcut", description = "Samo za testiranje: postani konobar bez odobrenja vlasnika")
public class DevStaffShortcutController {

    private final DevStaffShortcutService service;

    @PostMapping("/become")
    @Operation(summary = "Postani konobar (ili vlasnik) lokala odmah i dobij staff token",
            description = "Bez parametara: prvi aktivni lokal po imenu. venueId ili joinCode biraju lokal. "
                    + "owner=true daje i OWNER ulogu. Posle ovoga switch-role radi u oba smera.")
    public TokenResponse become(@RequestParam(required = false) UUID venueId,
                                @RequestParam(required = false) String joinCode,
                                @RequestParam(defaultValue = "false") boolean owner) {
        return service.becomeStaff(CurrentUser.requirePrincipal().userId(), venueId, joinCode, owner);
    }

    @PostMapping("/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Poništi: ugasi sve staff profile ovog naloga, da se pravi tok testira ispočetka")
    public void leave() {
        service.leaveAll(CurrentUser.requirePrincipal().userId());
    }
}
