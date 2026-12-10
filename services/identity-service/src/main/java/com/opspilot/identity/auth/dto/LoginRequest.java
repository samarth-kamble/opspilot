package com.opspilot.identity.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.opspilot.identity.user.entity.User;
import jakarta.validation.constraints.*;

public record LoginRequest(@NotBlank @Email @Size(max = 255) String email,
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) @NotBlank @Size(max = 72) String password) {
    public LoginRequest { email = User.normalizeEmail(email); }
    @Override public String toString() { return "LoginRequest[redacted]"; }
}
