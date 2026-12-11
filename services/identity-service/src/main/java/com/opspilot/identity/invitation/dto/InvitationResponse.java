package com.opspilot.identity.invitation.dto;

import java.time.Instant;
import java.util.UUID;
import com.opspilot.identity.invitation.entity.Invitation;
import com.opspilot.identity.invitation.enums.*;

public record InvitationResponse(UUID id, UUID organizationId, UUID inviterId, String email, InvitationRole role,
        InvitationStatus status, Instant expiresAt, Instant acceptedAt, Instant createdAt, Instant updatedAt) {
    public static InvitationResponse of(Invitation value, Instant now) {
        var status = value.getStatus() == InvitationStatus.PENDING && !value.getExpiresAt().isAfter(now)
                ? InvitationStatus.EXPIRED : value.getStatus();
        return new InvitationResponse(value.getId(), value.getOrganizationId(), value.getInviterId(), value.getEmail(),
                value.getRole(), status, value.getExpiresAt(), value.getAcceptedAt(), value.getCreatedAt(), value.getUpdatedAt());
    }
}
