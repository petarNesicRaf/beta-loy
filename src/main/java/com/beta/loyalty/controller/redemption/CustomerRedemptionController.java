package com.beta.loyalty.controller.redemption;

import com.beta.loyalty.security.CurrentUser;
import com.beta.loyalty.dto.redemption.CreateRedemptionCodeRequest;
import com.beta.loyalty.dto.redemption.CreateRedemptionRequestDto;
import com.beta.loyalty.dto.redemption.RedemptionCodeResponse;
import com.beta.loyalty.dto.redemption.RedemptionRequestDto;
import com.beta.loyalty.service.redemption.CustomerRedemptionCodeService;
import com.beta.loyalty.service.redemption.RedemptionRequestService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/customer/redemptions")
@Tag(name = "Customer Redemption", description = "Request rewards and view redemption history")
public class CustomerRedemptionController {

    private final RedemptionRequestService redemptionRequestService;
    private final CustomerRedemptionCodeService codeService;

    // --- Code flow (main): QR + 6-digit code shown to staff, points taken only when staff confirm ---

    @PostMapping("/venues/{venueId}/code")
    @Operation(summary = "Napravi QR/kod za nagradu",
            description = "Poeni se NE skidaju. Kod važi 5 minuta, samo u ovom lokalu. Isti zahtev za istu "
                    + "nagradu dok je kod aktivan vraća isti kod; za drugu nagradu vraća 409.")
    public RedemptionCodeResponse createCode(
            @PathVariable UUID venueId,
            @Valid @RequestBody CreateRedemptionCodeRequest req
    ) {
        UUID customerId = CurrentUser.requirePrincipal().userId();
        return codeService.create(customerId, venueId, req.rewardId());
    }

    @GetMapping("/venues/{venueId}/code/current")
    @Operation(summary = "Trenutni kod u lokalu",
            description = "Poslednji kod mušterije u lokalu (bilo kog statusa). Ekran sa QR kodom ovo poziva "
                    + "kad se otvori i na 2-3 s dok čeka konobara. 204 ako kod ne postoji.")
    public ResponseEntity<RedemptionCodeResponse> currentCode(@PathVariable UUID venueId) {
        UUID customerId = CurrentUser.requirePrincipal().userId();
        return codeService.current(customerId, venueId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping("/codes/{id}")
    public RedemptionCodeResponse code(@PathVariable UUID id) {
        UUID customerId = CurrentUser.requirePrincipal().userId();
        return codeService.getOne(customerId, id);
    }

    @PostMapping("/codes/{id}/cancel")
    @Operation(summary = "Otkaži kod", description = "Ništa nije skinuto; kod odmah postaje istekao.")
    public RedemptionCodeResponse cancelCode(@PathVariable UUID id) {
        UUID customerId = CurrentUser.requirePrincipal().userId();
        return codeService.cancel(customerId, id);
    }

    // --- Old request flow (kept; requests show up in the staff queue) ---

    @PostMapping("/venues/{venueId}/create")
    public RedemptionRequestDto create(
            @PathVariable UUID venueId,
            @Valid @RequestBody CreateRedemptionRequestDto req
    ) {
        UUID currUuid = CurrentUser.requirePrincipal().userId();
        return redemptionRequestService.create(currUuid, venueId, req);
    }

    @GetMapping
    public Page<RedemptionRequestDto> myHistory(Pageable pageable) {
        UUID customerId = CurrentUser.requirePrincipal().userId();
        return redemptionRequestService.getMyHistory(customerId, pageable);
    }

    @GetMapping("/{id}")
    public RedemptionRequestDto myOne(@PathVariable UUID id) {
        UUID customerId = CurrentUser.requirePrincipal().userId();
        return redemptionRequestService.getMyOne(customerId, id);
    }
}
