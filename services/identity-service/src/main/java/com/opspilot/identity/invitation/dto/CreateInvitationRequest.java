package com.opspilot.identity.invitation.dto;

import jakarta.validation.constraints.*;
import com.opspilot.identity.invitation.enums.InvitationRole;
import com.opspilot.identity.user.entity.User;

public record CreateInvitationRequest(@NotBlank @Email @Size(max = 255) String email, @NotNull InvitationRole role) {
    public CreateInvitationRequest { email = User.normalizeEmail(email); }
}
