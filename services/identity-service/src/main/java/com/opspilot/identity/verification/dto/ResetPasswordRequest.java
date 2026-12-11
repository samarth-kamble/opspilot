package com.opspilot.identity.verification.dto;

import jakarta.validation.constraints.*;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.opspilot.identity.auth.validation.RegistrationPassword;

public record ResetPasswordRequest(
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token,
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) @NotBlank @RegistrationPassword String newPassword) {
    @Override public String toString() { return "ResetPasswordRequest[redacted]"; }
}
