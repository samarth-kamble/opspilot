package com.opspilot.agent.investigation;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "investigations")
public class Investigation {

    @Id
    private UUID id;
    @Column(nullable = false, updatable = false)
    private UUID organizationId;
    @Column(nullable = false, updatable = false)
    private UUID incidentId;
    @Column(nullable = false, updatable = false)
    private UUID requestedBy;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private InvestigationStatus status;
    @Column(nullable = false, updatable = false)
    private Instant createdAt;
    @Column(nullable = false)
    private Instant updatedAt;
    private Instant startedAt;
    private Instant completedAt;
    @Version
    private Long version;

    protected Investigation() {
    }

    public Investigation(UUID organizationId, UUID incidentId, UUID requestedBy, Instant now) {
        this.id = UUID.randomUUID();
        this.organizationId = Objects.requireNonNull(organizationId);
        this.incidentId = Objects.requireNonNull(incidentId);
        this.requestedBy = Objects.requireNonNull(requestedBy);
        this.status = InvestigationStatus.PENDING;
        this.createdAt = Objects.requireNonNull(now);
        this.updatedAt = now;
    }

    public void transitionTo(InvestigationStatus next, Instant now) {
        if (!status.allows(next)) {
            throw new IllegalStateException("Invalid investigation status transition");
        }
        if (now.isBefore(updatedAt)) {
            throw new IllegalArgumentException("Investigation timestamps must be chronological");
        }
        if (next == InvestigationStatus.RUNNING) {
            startedAt = now;
        } else {
            completedAt = now;
        }
        status = next;
        updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getIncidentId() { return incidentId; }
    public UUID getRequestedBy() { return requestedBy; }
    public InvestigationStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public Long getVersion() { return version; }
}
