package com.opspilot.monitoring.healthcheck.entity;

import java.time.Instant;
import java.util.UUID;

import com.opspilot.monitoring.healthcheck.enums.HealthCheckErrorType;
import jakarta.persistence.*;

@Entity
@Table(name = "health_check_results")
public class HealthCheckResult {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "service_id", nullable = false, updatable = false)
    private UUID serviceId;

    @Column(name = "health_check_config_id", nullable = false, updatable = false)
    private UUID healthCheckConfigId;

    @Column(name = "is_success", nullable = false, updatable = false)
    private boolean success;

    @Column(name = "status_code", updatable = false)
    private Integer statusCode;

    @Column(name = "response_time_ms", updatable = false)
    private Long responseTimeMs;

    @Enumerated(EnumType.STRING)
    @Column(name = "error_type", length = 50, updatable = false)
    private HealthCheckErrorType errorType;

    @Column(name = "error_message", length = 500, updatable = false)
    private String errorMessage;

    @Column(name = "checked_at", nullable = false, updatable = false)
    private Instant checkedAt;

    protected HealthCheckResult() {
    }

    public HealthCheckResult(UUID organizationId, UUID serviceId, UUID healthCheckConfigId, boolean success,
            Integer statusCode, Long responseTimeMs, HealthCheckErrorType errorType, String errorMessage,
            Instant checkedAt) {
        this.organizationId = organizationId;
        this.serviceId = serviceId;
        this.healthCheckConfigId = healthCheckConfigId;
        this.success = success;
        this.statusCode = statusCode;
        this.responseTimeMs = responseTimeMs;
        this.errorType = errorType;
        this.errorMessage = errorMessage;
        this.checkedAt = checkedAt;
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

    public boolean isSuccess() {
        return success;
    }

    public Integer getStatusCode() {
        return statusCode;
    }

    public Long getResponseTimeMs() {
        return responseTimeMs;
    }

    public HealthCheckErrorType getErrorType() {
        return errorType;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public Instant getCheckedAt() {
        return checkedAt;
    }
}
