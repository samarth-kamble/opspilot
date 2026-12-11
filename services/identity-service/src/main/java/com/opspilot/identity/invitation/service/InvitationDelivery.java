package com.opspilot.identity.invitation.service;

import java.time.Instant;
import java.util.UUID;

/** Trusted delivery boundary. Never log the token or persist it in plaintext. */
public interface InvitationDelivery {
    void deliver(UUID invitationId, String email, String organizationName, String token, Instant expiresAt);
}
