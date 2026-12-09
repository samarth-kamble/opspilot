package com.opspilot.identity.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.opspilot.identity.auth.validation.RegistrationPassword;
import com.opspilot.identity.user.entity.User;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank @Size(max = 150) String name,
        @NotBlank @Email @Size(max = 255) String email,
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        @NotBlank @RegistrationPassword String password) {
    public RegisterRequest {
        name = name == null ? null : name.strip();
        email = User.normalizeEmail(email);
    }

    @Override
    public String toString() {
        return "RegisterRequest[redacted]";
    }
}
