package com.opspilot.agent.investigation;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "investigation_evidence")
public class InvestigationEvidence {

    public enum SourceType { INCIDENT_DETAILS, INCIDENT_TIMELINE, ALERT, HEALTH_OBSERVATION, KNOWLEDGE_DOCUMENT }

    @Id
    private UUID id;
    @Column(nullable = false, updatable = false)
    private UUID investigationId;
    @Column(nullable = false, updatable = false)
    private UUID organizationId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 32)
    private SourceType sourceType;
    @Column(nullable = false, updatable = false, length = 512)
    private String sourceReference;
    @Column(nullable = false, updatable = false, length = 16000)
    private String content;
    @Column(nullable = false, updatable = false)
    private Instant capturedAt;

    protected InvestigationEvidence() {
    }

    public InvestigationEvidence(Investigation investigation, SourceType sourceType,
            String sourceReference, String content, Instant capturedAt) {
        this.id = UUID.randomUUID();
        this.investigationId = investigation.getId();
        this.organizationId = investigation.getOrganizationId();
        this.sourceType = sourceType;
        this.sourceReference = sourceReference;
        this.content = content;
        this.capturedAt = capturedAt;
    }

    public UUID getId() { return id; }
    public UUID getInvestigationId() { return investigationId; }
    public UUID getOrganizationId() { return organizationId; }
    public SourceType getSourceType() { return sourceType; }
    public String getSourceReference() { return sourceReference; }
    public String getContent() { return content; }
    public Instant getCapturedAt() { return capturedAt; }
}
