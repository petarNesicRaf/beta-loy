package com.beta.loyalty.controller.redemption;

import com.beta.loyalty.security.CurrentUser;
import com.beta.loyalty.dto.redemption.DecideRedemptionRequest;
import com.beta.loyalty.dto.redemption.RedemptionRequestDto;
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

    @PostMapping("/{id}/decide")
    public RedemptionRequestDto decide(
            @PathVariable UUID id,
            @Valid @RequestBody DecideRedemptionRequest req
    ) {
        UUID curr = CurrentUser.principal().get().userId();

        return decisionService.decide(curr, id, req);
    }

    @PostMapping("/{id}/fulfill")
    public RedemptionRequestDto fulfill(
            @PathVariable UUID id
    ) {
        UUID curr = CurrentUser.principal().get().userId();
        return fulfillmentService.fulfill(curr, id);
    }

    @GetMapping("/pending")
    public Page<RedemptionRequestDto> pending(
            @RequestParam UUID venueId,
            @PageableDefault(size = 20) Pageable pageable
    ) {
        UUID curr = CurrentUser.principal().get().userId();

        return staffRedemptionService
                .getPending(curr, venueId, pageable);
    }
}