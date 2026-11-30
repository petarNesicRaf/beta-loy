package com.beta.loyalty.controller.receipt;

import com.beta.loyalty.dto.receipt.ReceiptClaimAllocationResponse;
import com.beta.loyalty.dto.receipt.ReceiptClaimEqualSplitRequest;
import com.beta.loyalty.dto.receipt.ReceiptClaimRequest;
import com.beta.loyalty.dto.receipt.ReceiptClaimResponse;
import com.beta.loyalty.dto.receipt.ReceiptClaimSplitRequest;
import com.beta.loyalty.dto.receipt.ReceiptClaimSplitResponse;
import com.beta.loyalty.service.receipt.ReceiptClaimService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/customer/receipts")
@Tag(
        name = "Receipt Claim",
        description = "Sluzi za sad za fejk skeniranje (claim) fiskalnih racuna"
)
public class ReceiptClaimController {
    private final ReceiptClaimService receiptClaimService;

    //skeniranje
    //trenutno klijent salje pib, koliko je potrosio, tj fejkuje ceo racun
    //dok u produkciji salje se qrRaw string gde ce da se nalazi link do drzavnog sajta za racune
    //odatle verifikuje i svlaci racun
    @PostMapping("/claim")
    public ReceiptClaimResponse claim(@Valid @RequestBody ReceiptClaimRequest req) {
        // For now: mimic auth by header
        // Later: replace with @AuthenticationPrincipal and pull customerId from JWT
        return receiptClaimService.claimIndividual(req);
    }

    // Isto skeniranje, ali poeni se dele izmedju inicijatora i njegovih prijatelja
    // (EQUAL ili CUSTOM procenat po ucesniku). Svaki prijatelj mora da prihvati svoj deo
    // pre nego sto mu se poeni dodele - videti /splits/{allocationId}/accept ispod.
    @PostMapping("/claim/split")
    public ReceiptClaimSplitResponse claimSplit(@Valid @RequestBody ReceiptClaimSplitRequest req) {
        return receiptClaimService.claimSplit(req);
    }

    // Mobile-friendly shortcut: user just ticks friends in the app and sends their ids -
    // always an EQUAL split. Same underlying flow as /claim/split, no per-friend percentages.
    @PostMapping("/claim/split/equal")
    public ReceiptClaimSplitResponse claimSplitEqual(@Valid @RequestBody ReceiptClaimEqualSplitRequest req) {
        return receiptClaimService.claimSplitEqual(req);
    }

    @PostMapping("/splits/{allocationId}/accept")
    public ReceiptClaimAllocationResponse acceptSplit(@PathVariable UUID allocationId) {
        return receiptClaimService.respondToAllocation(allocationId, true);
    }

    @PostMapping("/splits/{allocationId}/decline")
    public ReceiptClaimAllocationResponse declineSplit(@PathVariable UUID allocationId) {
        return receiptClaimService.respondToAllocation(allocationId, false);
    }

    // Split zahtevi koji cekaju na moj odgovor (ja sam prijatelj kome je racun podeljen).
    @GetMapping("/splits/pending")
    public Page<ReceiptClaimAllocationResponse> pendingSplits(@PageableDefault(size = 20) Pageable pageable) {
        return receiptClaimService.listPendingAllocationsForMe(pageable);
    }
}
