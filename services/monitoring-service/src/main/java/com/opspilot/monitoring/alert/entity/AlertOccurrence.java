package com.opspilot.monitoring.alert.entity;

import com.opspilot.monitoring.healthcheck.enums.HealthCheckErrorType;
import com.opspilot.monitoring.healthtransition.enums.HealthTransitionEventType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "alert_occurrences")
public class AlertOccurrence {
    @Id
    private UUID id;

    private UUID organizationId;

    private UUID serviceId;

    private UUID alertId;

    private UUID sourceEventId;

    @Enumerated(EnumType.STRING)
    private HealthTransitionEventType eventType;

    private Instant observedAt;

    private Integer httpStatusCode;

    @Enumerated(EnumType.STRING)
    private HealthCheckErrorType errorType;

    @Column(insertable = false, updatable = false)
    private Instant createdAt;

    protected AlertOccurrence() {}

    public UUID getId() {
        return id;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public UUID getServiceId() {
        return serviceId;
    }

    public UUID getAlertId() {
        return alertId;
    }

    public UUID getSourceEventId() {
        return sourceEventId;
    }

    public HealthTransitionEventType getEventType() {
        return eventType;
    }

    public Instant getObservedAt() {
        return observedAt;
    }

    public Integer getHttpStatusCode() {
        return httpStatusCode;
    }

    public HealthCheckErrorType getErrorType() {
        return errorType;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
