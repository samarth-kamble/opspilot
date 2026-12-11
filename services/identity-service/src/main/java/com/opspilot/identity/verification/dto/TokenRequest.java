package com.opspilot.identity.verification.dto;

import jakarta.validation.constraints.*;
import com.fasterxml.jackson.annotation.JsonProperty;

public record TokenRequest(@JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token) {
    @Override public String toString() { return "TokenRequest[redacted]"; }
}
