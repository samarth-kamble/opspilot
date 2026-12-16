package com.opspilot.monitoring.healthstate.entity;

import java.time.Instant;
import java.util.UUID;

import com.opspilot.monitoring.healthstate.enums.HealthStatus;
import com.opspilot.monitoring.healthstate.domain.HealthStateMachine.State;
import jakarta.persistence.*;

@Entity
@Table(name = "service_health_states")
public class ServiceHealthState {
    @Id
    @Column(name = "service_id")
    private UUID serviceId;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private HealthStatus status = HealthStatus.UNKNOWN;

    @Column(name = "consecutive_failures", nullable = false)
    private int consecutiveFailures;

    @Column(name = "consecutive_successes", nullable = false)
    private int consecutiveSuccesses;

    @Column(name = "last_checked_at")
    private Instant lastCheckedAt;

    @Column(name = "last_observation_at")
    private Instant lastObservationAt;

    @Column(name = "last_success_at")
    private Instant lastSuccessAt;

    @Column(name = "last_failure_at")
    private Instant lastFailureAt;

    @Column(name = "last_response_time_ms")
    private Long lastResponseTimeMs;

    @Column(name = "status_changed_at", nullable = false)
    private Instant statusChangedAt;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ServiceHealthState() {
    }

    public ServiceHealthState(UUID organizationId, UUID serviceId) {
        this.organizationId = organizationId;
        this.serviceId = serviceId;
    }

    @PrePersist
    protected void onCreate() {
        updatedAt = Instant.now();
        if (statusChangedAt == null) {
            statusChangedAt = updatedAt;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getServiceId() {
        return serviceId;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public HealthStatus getStatus() {
        return status;
    }

    public int getConsecutiveFailures() {
        return consecutiveFailures;
    }

    public int getConsecutiveSuccesses() {
        return consecutiveSuccesses;
    }

    public Instant getLastCheckedAt() {
        return lastCheckedAt;
    }

    public Instant getLastSuccessAt() {
        return lastSuccessAt;
    }

    public Instant getLastFailureAt() {
        return lastFailureAt;
    }

    public Long getLastResponseTimeMs() {
        return lastResponseTimeMs;
    }

    public Instant getStatusChangedAt() {
        return statusChangedAt;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void changeStatus(HealthStatus status, Instant changedAt) {
        if (this.status != status) {
            this.status = status;
            this.statusChangedAt = changedAt;
        }
    }

    public void resetObservations(HealthStatus status, Instant now) {
        changeStatus(status, now);
        consecutiveFailures = 0;
        consecutiveSuccesses = 0;
        lastCheckedAt = null;
        lastSuccessAt = null;
        lastFailureAt = null;
        lastResponseTimeMs = null;
        lastObservationAt = null;
    }

    public Instant getLastObservationAt() {
        return lastObservationAt == null ? lastCheckedAt : lastObservationAt;
    }

    public State snapshot() {
        return new State(status, consecutiveFailures, consecutiveSuccesses, lastCheckedAt, lastSuccessAt,
                lastFailureAt, lastResponseTimeMs, statusChangedAt);
    }

    public void recordObservation(State next, Instant checkedAt) {
        status = next.status();
        consecutiveFailures = next.failures();
        consecutiveSuccesses = next.successes();
        lastCheckedAt = next.lastCheckedAt();
        lastSuccessAt = next.lastSuccessAt();
        lastFailureAt = next.lastFailureAt();
        lastResponseTimeMs = next.lastResponseTimeMs();
        statusChangedAt = next.statusChangedAt();
        lastObservationAt = checkedAt;
    }
}
