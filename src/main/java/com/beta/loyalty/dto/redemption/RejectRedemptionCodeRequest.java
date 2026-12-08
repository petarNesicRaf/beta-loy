package com.beta.loyalty.dto.redemption;

import jakarta.validation.constraints.Size;

/** Optional reason staff give when pressing "Odbij"; shown to the customer. */
public record RejectRedemptionCodeRequest(
        @Size(max = 300) String reason
) {
}
