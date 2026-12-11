package com.opspilot.identity.invitation.entity;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;
import com.opspilot.identity.common.entity.PersistentEntity;
import com.opspilot.identity.invitation.enums.*;
import com.opspilot.identity.user.entity.User;

@Entity
@Table(name = "invitations")
public class Invitation extends PersistentEntity {
    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;
    @Column(name = "inviter_id", nullable = false)
    private UUID inviterId;
    @Column(nullable = false, length = 255)
    private String email;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private InvitationRole role;
    @Column(name = "token_hash", nullable = false, length = 255)
    private String tokenHash;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private InvitationStatus status = InvitationStatus.PENDING;
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
    @Column(name = "accepted_at")
    private Instant acceptedAt;

    @PrePersist @PreUpdate
    private void normalizeEmailBeforeWrite() { email = User.normalizeEmail(email); }
    public UUID getOrganizationId() { return organizationId; }
    public void setOrganizationId(UUID value) { organizationId = value; }
    public UUID getInviterId() { return inviterId; }
    public void setInviterId(UUID value) { inviterId = value; }
    public String getEmail() { return email; }
    public void setEmail(String value) { email = User.normalizeEmail(value); }
    public InvitationRole getRole() { return role; }
    public void setRole(InvitationRole value) { role = value; }
    public String getTokenHash() { return tokenHash; }
    public void setTokenHash(String value) { tokenHash = value; }
    public InvitationStatus getStatus() { return status; }
    public void setStatus(InvitationStatus value) { status = value; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant value) { expiresAt = value; }
    public Instant getAcceptedAt() { return acceptedAt; }
    public void setAcceptedAt(Instant value) { acceptedAt = value; }
}
