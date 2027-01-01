package com.opspilot.agent.investigation;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "investigation_results")
public class InvestigationResult {

    public enum Confidence { LOW, MEDIUM, HIGH }

    @Id
    private UUID investigationId;
    @Column(nullable = false, updatable = false)
    private UUID organizationId;
    @Column(nullable = false, updatable = false, length = 4000)
    private String probableRootCause;
    @Column(nullable = false, updatable = false, length = 8000)
    private String summary;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false)
    private List<String> recoverySteps;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 16)
    private Confidence confidence;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false)
    private List<String> limitations;
    @Column(nullable = false, updatable = false, length = 160)
    private String modelIdentifier;
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    protected InvestigationResult() {
    }

    public InvestigationResult(Investigation investigation, String probableRootCause, String summary,
            List<String> recoverySteps, Confidence confidence, List<String> limitations,
            String modelIdentifier, Instant createdAt) {
        this.investigationId = investigation.getId();
        this.organizationId = investigation.getOrganizationId();
        this.probableRootCause = probableRootCause;
        this.summary = summary;
        this.recoverySteps = List.copyOf(recoverySteps);
        this.confidence = confidence;
        this.limitations = List.copyOf(limitations);
        this.modelIdentifier = modelIdentifier;
        this.createdAt = createdAt;
    }

    public UUID getInvestigationId() { return investigationId; }
    public UUID getOrganizationId() { return organizationId; }
    public String getProbableRootCause() { return probableRootCause; }
    public String getSummary() { return summary; }
    public List<String> getRecoverySteps() { return List.copyOf(recoverySteps); }
    public Confidence getConfidence() { return confidence; }
    public List<String> getLimitations() { return List.copyOf(limitations); }
    public String getModelIdentifier() { return modelIdentifier; }
    public Instant getCreatedAt() { return createdAt; }
}
