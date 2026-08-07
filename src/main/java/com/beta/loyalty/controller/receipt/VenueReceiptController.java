package com.beta.loyalty.controller.receipt;

import com.beta.loyalty.dto.receipt.ReceiptResponse;
import com.beta.loyalty.security.AuthPrincipal;
import com.beta.loyalty.security.CurrentUser;
import com.beta.loyalty.service.receipt.StaffReceiptService;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

// Owner-only: voiding a receipt is not one of staff's two permitted actions
// (decide redemptions, view scan history) - see StaffReceiptController for that.
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/venue/receipts")
@PreAuthorize("hasRole('OWNER')")
@Tag(name = "Venue - Receipts", description = "Void fraudulent receipts")
public class VenueReceiptController {

    private final StaffReceiptService staffReceiptService;

    @PatchMapping("/{receiptId}/void")
    public ReceiptResponse voidReceipt(@PathVariable UUID receiptId) {
        AuthPrincipal p = CurrentUser.requirePrincipal();
        return staffReceiptService.voidReceipt(p.userId(), p.tenantId(), receiptId);
    }
}