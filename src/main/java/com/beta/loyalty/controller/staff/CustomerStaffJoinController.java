package com.beta.loyalty.controller.staff;

import com.beta.loyalty.dto.staff.CreateStaffJoinRequest;
import com.beta.loyalty.dto.staff.StaffJoinRequestResponse;
import com.beta.loyalty.security.CurrentUser;
import com.beta.loyalty.service.staff.StaffJoinService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

// A person signed in with Google/Apple (customer token) asks to work at a venue. Once the owner
// approves, POST /api/v1/auth/switch-role {"role":"STAFF"} gives them a staff token.
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/customer/staff-requests")
@Tag(name = "Staff join requests", description = "\"Radim u lokalu\": pošalji kod lokala, vlasnik odobrava")
public class CustomerStaffJoinController {

    private final StaffJoinService staffJoinService;

    @PostMapping
    @Operation(summary = "Pošalji zahtev kodom lokala",
            description = "Isti zahtev dok čeka vraća postojeći. 404 nepostojeći kod, 409 već radi u lokalu/firmi "
                    + "ili previše zahteva na čekanju, 429 previše pogrešnih kodova.")
    public StaffJoinRequestResponse request(@Valid @RequestBody CreateStaffJoinRequest req) {
        return staffJoinService.request(CurrentUser.requirePrincipal().userId(), req.joinCode());
    }

    @GetMapping("/mine")
    @Operation(summary = "Moji zahtevi i njihov status (aplikacija proverava dok je PENDING)")
    public List<StaffJoinRequestResponse> mine() {
        return staffJoinService.mine(CurrentUser.requirePrincipal().userId());
    }

    @PostMapping("/{id}/cancel")
    public StaffJoinRequestResponse cancel(@PathVariable UUID id) {
        return staffJoinService.cancel(CurrentUser.requirePrincipal().userId(), id);
    }
}
