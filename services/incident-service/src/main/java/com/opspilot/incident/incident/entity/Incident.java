package com.opspilot.incident.incident.entity;

import com.opspilot.incident.incident.enums.Severity;
import com.opspilot.incident.incident.enums.Source;
import com.opspilot.incident.incident.enums.Status;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

@Entity
@Table(name = "incidents")
public class Incident {
    @Id
    @GeneratedValue
    private UUID id;

    private UUID organizationId;

    @Column(length = 200)
    private String title;

    @Column(length = 4000)
    private String description;

    @Enumerated(EnumType.STRING)
    private Severity severity;

    @Enumerated(EnumType.STRING)
    private Status status = Status.OPEN;

    @Enumerated(EnumType.STRING)
    private Source source;

    private UUID correlationServiceId;

    private UUID assignedTo;

    private UUID createdBy;

    private Instant openedAt;

    private Instant investigatingAt;

    private Instant mitigatedAt;

    private Instant resolvedAt;

    @Column(length = 4000)
    private String resolutionSummary;

    @Column(length = 4000)
    private String rootCause;

    @CreationTimestamp
    private Instant createdAt;

    @UpdateTimestamp
    private Instant updatedAt;

    @Version
    private long version;

    protected Incident() {
    }

    public Incident(UUID organizationId,
            String title,
            String description,
            Severity severity,
            Source source,
            UUID createdBy,
            Instant openedAt) {
        this.organizationId = organizationId;
        this.title = title;
        this.description = description;
        this.severity = severity;
        this.source = source;
        this.createdBy = createdBy;
        this.openedAt = openedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public Severity getSeverity() {
        return severity;
    }

    public Status getStatus() {
        return status;
    }

    public Source getSource() {
        return source;
    }

    public UUID getAssignedTo() {
        return assignedTo;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public Instant getOpenedAt() {
        return openedAt;
    }

    public Instant getInvestigatingAt() {
        return investigatingAt;
    }

    public Instant getMitigatedAt() {
        return mitigatedAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public String getResolutionSummary() {
        return resolutionSummary;
    }

    public String getRootCause() {
        return rootCause;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getVersion() {
        return version;
    }

    public void revise(String title, String description, String rootCause, Severity severity) {
        this.title = title;
        this.description = description;
        this.rootCause = rootCause;
        this.severity = severity;
    }

    public void assign(UUID userId) {
        assignedTo = userId;
    }

    public boolean canAdvanceTo(Status next) {
        return switch (status) {
            case OPEN -> next == Status.INVESTIGATING || next == Status.MITIGATED || next == Status.RESOLVED;
            case INVESTIGATING -> next == Status.MITIGATED || next == Status.RESOLVED;
            case MITIGATED -> next == Status.RESOLVED;
            case RESOLVED -> false;
        };
    }

    public void advance(Status next, Instant now, String summary, String cause) {
        if (!canAdvanceTo(next)) throw new IllegalStateException("Invalid transition");
        switch (next) {
            case INVESTIGATING -> investigatingAt = now;
            case MITIGATED -> mitigatedAt = now;
            case RESOLVED -> {
                resolvedAt = now;
                resolutionSummary = summary;
                rootCause = cause;
            }
            case OPEN -> throw new IllegalStateException("Cannot reopen");
        }
        status = next;
    }

    public static Incident correlated(UUID organization, UUID service, String title, String description,
            Severity severity, Instant now) {
        var incident = new Incident(organization, title, description, severity, Source.ALERT_CORRELATION, null, now);
        incident.correlationServiceId = service;
        return incident;
    }
}
