package com.opspilot.monitoring.healthcheck.entity;

import java.time.Instant;
import java.util.UUID;

import com.opspilot.monitoring.common.entity.CreatedUpdatedEntity;
import com.opspilot.monitoring.healthcheck.enums.HealthCheckMethod;
import jakarta.persistence.*;

@Entity
@Table(name = "health_check_configs")
public class HealthCheckConfig extends CreatedUpdatedEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "service_id", nullable = false, updatable = false)
    private UUID serviceId;

    @Column(name = "endpoint_url", nullable = false, columnDefinition = "text")
    private String endpointUrl;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private HealthCheckMethod method = HealthCheckMethod.GET;

    @Column(name = "expected_status_min", nullable = false)
    private int expectedStatusMin = 200;

    @Column(name = "expected_status_max", nullable = false)
    private int expectedStatusMax = 299;

    @Column(name = "interval_seconds", nullable = false)
    private int intervalSeconds = 30;

    @Column(name = "timeout_ms", nullable = false)
    private int timeoutMs = 5000;

    @Column(name = "failure_threshold", nullable = false)
    private int failureThreshold = 3;

    @Column(name = "recovery_threshold", nullable = false)
    private int recoveryThreshold = 2;

    @Column(name = "is_enabled", nullable = false)
    private boolean enabled = true;

    @Column(name = "next_check_at")
    private Instant nextCheckAt;

    @Column(nullable = false)
    private long revision = 1;

    @Column(name = "lease_owner")
    private UUID leaseOwner;

    @Column(name = "lease_expires_at")
    private Instant leaseExpiresAt;

    @Column(name = "active_execution_id")
    private UUID activeExecutionId;

    public long getRevision() {
        return revision;
    }

    public void advanceRevision() {
        revision = Math.incrementExact(revision);
        leaseOwner = null;
        leaseExpiresAt = null;
        activeExecutionId = null;
    }

    protected HealthCheckConfig() {
    }

    public HealthCheckConfig(UUID organizationId, UUID serviceId, String endpointUrl) {
        this.organizationId = organizationId;
        this.serviceId = serviceId;
        this.endpointUrl = endpointUrl;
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

    public String getEndpointUrl() {
        return endpointUrl;
    }

    public HealthCheckMethod getMethod() {
        return method;
    }

    public int getExpectedStatusMin() {
        return expectedStatusMin;
    }

    public int getExpectedStatusMax() {
        return expectedStatusMax;
    }

    public int getIntervalSeconds() {
        return intervalSeconds;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public int getFailureThreshold() {
        return failureThreshold;
    }

    public int getRecoveryThreshold() {
        return recoveryThreshold;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Instant getNextCheckAt() {
        return nextCheckAt;
    }

    public void configureRequest(String endpointUrl, HealthCheckMethod method, int statusMin, int statusMax) {
        this.endpointUrl = endpointUrl;
        this.method = method;
        this.expectedStatusMin = statusMin;
        this.expectedStatusMax = statusMax;
    }

    public void configureTiming(int intervalSeconds, int timeoutMs, int failureThreshold, int recoveryThreshold) {
        this.intervalSeconds = intervalSeconds;
        this.timeoutMs = timeoutMs;
        this.failureThreshold = failureThreshold;
        this.recoveryThreshold = recoveryThreshold;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public void setNextCheckAt(Instant nextCheckAt) {
        this.nextCheckAt = nextCheckAt;
    }
}
