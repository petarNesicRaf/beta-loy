package com.beta.loyalty.controller.receipt;

import com.beta.loyalty.dto.receipt.ReceiptResponse;
import com.beta.loyalty.security.AuthPrincipal;
import com.beta.loyalty.security.CurrentUser;
import com.beta.loyalty.service.receipt.StaffReceiptService;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

// Staff-shared area: hasRole('STAFF') - owners pass automatically via the role hierarchy.
// This is one of the two endpoints staff mobile is explicitly scoped to (the other is
// POST /api/staff/redemptions/{id}/decide). Voiding a receipt is an owner-only action -
// see VenueReceiptController.
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/staff/receipts")
@PreAuthorize("hasRole('STAFF')")
@Tag(name = "Staff - Receipts", description = "Scanned receipt history for a venue")
public class StaffReceiptController {

    private final StaffReceiptService staffReceiptService;

    @GetMapping
    public Page<ReceiptResponse> listReceipts(
            @RequestParam UUID venueId,
            Pageable pageable) {
        AuthPrincipal p = CurrentUser.requirePrincipal();
        return staffReceiptService.listReceipts(p.userId(), p.tenantId(), venueId, pageable);
    }
}