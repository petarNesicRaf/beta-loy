package com.beta.loyalty.dto.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

// nonce: the RAW nonce the client generated; the client must have sent its SHA-256 (hex) to
// Apple, which echoes that hash in the token. Optional, but required if the token carries one.
// fullName: Apple only hands the user's name to the client on the very first authorization (it
// is never inside the token), so the client forwards it here; only used when creating the account.
public record AppleLoginRequest(
        @NotBlank String idToken,
        @Size(max = 256) String nonce,
        @Size(max = 100) String fullName
) {
}
