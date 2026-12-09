package com.opspilot.identity.verification.entity;

import com.opspilot.identity.common.entity.PersistentEntity;
import com.opspilot.identity.verification.enums.VerificationType;

import java.time.Instant;
import jakarta.persistence.*;

@Entity
@Table(name = "verifications")
public class Verification extends PersistentEntity {
    @Column(name = "identifier", nullable = false, length = 255)
    private String identifier;

    @Column(name = "value_hash", nullable = false, length = 255)
    private String valueHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 30)
    private VerificationType type;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at", nullable = true)
    private Instant consumedAt;

    public Verification() {}

    public String getIdentifier() { return identifier; }
    public void setIdentifier(String identifier) { this.identifier = identifier; }
    public String getValueHash() { return valueHash; }
    public void setValueHash(String valueHash) { this.valueHash = valueHash; }
    public VerificationType getType() { return type; }
    public void setType(VerificationType type) { this.type = type; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
    public Instant getConsumedAt() { return consumedAt; }
    public void setConsumedAt(Instant consumedAt) { this.consumedAt = consumedAt; }
}
