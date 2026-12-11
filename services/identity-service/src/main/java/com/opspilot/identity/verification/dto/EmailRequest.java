package com.opspilot.identity.verification.dto;

import jakarta.validation.constraints.*;
import com.opspilot.identity.user.entity.User;

public record EmailRequest(@NotBlank @Email @Size(max = 255) String email) {
    public EmailRequest { email = User.normalizeEmail(email); }
}
