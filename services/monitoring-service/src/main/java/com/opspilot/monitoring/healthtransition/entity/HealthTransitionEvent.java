package com.opspilot.monitoring.healthtransition.entity;

import com.opspilot.monitoring.healthcheck.enums.HealthCheckErrorType;
import com.opspilot.monitoring.healthstate.enums.HealthStatus;
import com.opspilot.monitoring.healthtransition.enums.HealthTransitionEventType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import com.opspilot.monitoring.healthcheck.observation.HealthCheckObservation;
import com.opspilot.monitoring.healthcheck.observation.ObservationProcessingResult;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "health_transition_events")
public class HealthTransitionEvent {
    @Id
    private UUID id;

    private UUID organizationId;

    private UUID serviceId;

    private UUID healthCheckConfigId;

    private UUID executionId;

    private Long configurationRevision;

    @Enumerated(EnumType.STRING)
    private HealthTransitionEventType eventType;

    @Enumerated(EnumType.STRING)
    private HealthStatus previousStatus;

    @Enumerated(EnumType.STRING)
    private HealthStatus currentStatus;

    private Instant observedAt;

    @Column(insertable = false, updatable = false)
    private Instant createdAt;

    private Instant processedAt;

    @Column(insertable = false, updatable = false)
    private long eventSequence;

    private Integer httpStatusCode;

    @Enumerated(EnumType.STRING)
    private HealthCheckErrorType errorType;

    protected HealthTransitionEvent() {}

    public HealthTransitionEvent(HealthTransitionEventType type, HealthCheckObservation observation,
            ObservationProcessingResult result) {
        id = UUID.randomUUID();
        organizationId = observation.organizationId();
        serviceId = observation.serviceId();
        healthCheckConfigId = observation.configurationId();
        executionId = result.executionId();
        configurationRevision = observation.configurationRevision();
        eventType = type;
        previousStatus = result.previousStatus();
        currentStatus = result.currentStatus();
        observedAt = result.checkedAt();
        httpStatusCode = observation.outcome().statusCode();
        var category = observation.outcome().errorCategory();
        errorType = category == null ? null : HealthCheckErrorType.valueOf(category.name());
    }

    public UUID getId() {
        return id;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public UUID getServiceId() {
        return serviceId;
    }

    public UUID getHealthCheckConfigId() {
        return healthCheckConfigId;
    }

    public UUID getExecutionId() {
        return executionId;
    }

    public Long getConfigurationRevision() {
        return configurationRevision;
    }

    public HealthTransitionEventType getEventType() {
        return eventType;
    }

    public HealthStatus getPreviousStatus() {
        return previousStatus;
    }

    public HealthStatus getCurrentStatus() {
        return currentStatus;
    }

    public Instant getObservedAt() {
        return observedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }

    public long getEventSequence() {
        return eventSequence;
    }

    public Integer getHttpStatusCode() {
        return httpStatusCode;
    }

    public HealthCheckErrorType getErrorType() {
        return errorType;
    }
}
