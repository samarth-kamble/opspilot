package com.opspilot.identity.invitation.dto;

import java.util.UUID;
import com.opspilot.identity.invitation.enums.InvitationRole;

public record AcceptedInvitationResponse(UUID organizationId, UUID membershipId, InvitationRole role) {}
