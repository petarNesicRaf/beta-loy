package com.beta.loyalty.controller.redemption;

import com.beta.loyalty.security.CurrentUser;
import com.beta.loyalty.dto.redemption.DecideRedemptionRequest;
import com.beta.loyalty.dto.redemption.RedemptionRequestDto;
import com.beta.loyalty.dto.redemption.RejectRedemptionCodeRequest;
import com.beta.loyalty.dto.redemption.StaffRedemptionCodeResponse;
import com.beta.loyalty.service.redemption.StaffRedemptionCodeService;
import io.swagger.v3.oas.annotations.Operation;
import com.beta.loyalty.service.redemption.RedemptionDecisionService;
import com.beta.loyalty.service.redemption.RedemptionFulfillmentService;
import com.beta.loyalty.service.redemption.StaffRedemptionService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

// Staff-shared area: hasRole('STAFF') - owners pass automatically via the ROLE_OWNER > ROLE_STAFF
// hierarchy (SecurityConfig). This is not the /decide + /receipts-only pair from the spec's literal
// two endpoints - pending/fulfill were kept staff-reachable too since a cashier needs to see what's
// pending and mark it handed over, not just decide blind.
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/staff/redemptions")
@PreAuthorize("hasRole('STAFF')")
@Tag(
        name = "Staff Redemption ",
        description = "Ovo je staff strana aplikacije, kada pristigne zahtev za dobijanje nagrade. Ovde staff ima metode" +
                " da prelista pending zahteve za nagrade(poll), da odluci sta ce da radi sa tom nagradom i da donese odluku."
)
public class StaffRedemptionController {
    private final RedemptionDecisionService decisionService;
    private final RedemptionFulfillmentService fulfillmentService;
    private final StaffRedemptionService staffRedemptionService;
    private final StaffRedemptionCodeService codeService;

    // --- Scanner (main staff screen). {code} = the 6 digits, or the scanned QR text "LOYAL-RWD:123456"
    // (URL-encoded). Errors come back with a Serbian message: 404 nepostojeći kod, 403 drugi lokal,
    // 409 istekao / već iskorišćen / odbijen / nema dovoljno poena, 429 previše pogrešnih kodova. ---

    @GetMapping("/codes/{code}")
    @Operation(summary = "Skeniran kod: ko je mušterija, koja nagrada, koliko košta i koliko poena ostaje")
    public StaffRedemptionCodeResponse previewCode(
            @PathVariable String code,
            @RequestParam UUID venueId
    ) {
        UUID curr = CurrentUser.requirePrincipal().userId();
        return codeService.preview(curr, venueId, code);
    }

    @PostMapping("/codes/{code}/confirm")
    @Operation(summary = "Potvrdi: skida poene mušteriji i beleži koji konobar je potvrdio")
    public StaffRedemptionCodeResponse confirmCode(
            @PathVariable String code,
            @RequestParam UUID venueId
    ) {
        UUID curr = CurrentUser.requirePrincipal().userId();
        return codeService.confirm(curr, venueId, code);
    }

    @PostMapping("/codes/{code}/reject")
    @Operation(summary = "Odbij: poeni se ne skidaju")
    public StaffRedemptionCodeResponse rejectCode(
            @PathVariable String code,
            @RequestParam UUID venueId,
            @Valid @RequestBody(required = false) RejectRedemptionCodeRequest req
    ) {
        UUID curr = CurrentUser.requirePrincipal().userId();
        return codeService.reject(curr, venueId, code, req == null ? null : req.reason());
    }

    // --- Old queue (secondary screen) ---

    @PostMapping("/{id}/decide")
    public RedemptionRequestDto decide(
            @PathVariable UUID id,
            @Valid @RequestBody DecideRedemptionRequest req
    ) {
        UUID curr = CurrentUser.requirePrincipal().userId();

        return decisionService.decide(curr, id, req);
    }

    @PostMapping("/{id}/fulfill")
    public RedemptionRequestDto fulfill(
            @PathVariable UUID id
    ) {
        UUID curr = CurrentUser.requirePrincipal().userId();
        return fulfillmentService.fulfill(curr, id);
    }

    @GetMapping("/pending")
    public Page<RedemptionRequestDto> pending(
            @RequestParam UUID venueId,
            @PageableDefault(size = 20) Pageable pageable
    ) {
        UUID curr = CurrentUser.requirePrincipal().userId();

        return staffRedemptionService
                .getPending(curr, venueId, pageable);
    }
}