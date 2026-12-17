package com.opspilot.monitoring.healthcheck.observation;

import java.time.Instant;
import java.util.UUID;

import com.opspilot.monitoring.healthstate.enums.HealthStatus;

public record ObservationProcessingResult(UUID executionId, Instant checkedAt, boolean accepted,
        RejectionReason rejectionReason, HealthStatus previousStatus, HealthStatus currentStatus) {
    public boolean transitioned() {
        return accepted && previousStatus != currentStatus;
    }

    public enum RejectionReason {
        RESOURCE_MISMATCH, INACTIVE, PAUSED, STALE_REVISION, STALE_LEASE, DUPLICATE, OUT_OF_ORDER
    }
}
