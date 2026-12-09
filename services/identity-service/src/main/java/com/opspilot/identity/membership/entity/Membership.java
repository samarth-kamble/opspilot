package com.opspilot.identity.membership.entity;

import com.opspilot.identity.common.entity.PersistentEntity;
import com.opspilot.identity.membership.enums.MembershipRole;

import java.util.UUID;
import jakarta.persistence.*;

@Entity
@Table(name = "memberships")
public class Membership extends PersistentEntity {
    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20)
    private MembershipRole role;

    public Membership() {}

    public UUID getUserId() { return userId; }
    public void setUserId(UUID userId) { this.userId = userId; }
    public UUID getOrganizationId() { return organizationId; }
    public void setOrganizationId(UUID organizationId) { this.organizationId = organizationId; }
    public MembershipRole getRole() { return role; }
    public void setRole(MembershipRole role) { this.role = role; }
}
