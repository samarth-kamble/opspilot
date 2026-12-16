package com.opspilot.monitoring.healthcheck.observation;

import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

import com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome;

public record HealthCheckObservation(UUID executionId, UUID organizationId, UUID serviceId, UUID configurationId,
        long configurationRevision, HealthCheckOutcome outcome) {
    public HealthCheckObservation {
        Objects.requireNonNull(executionId);
        Objects.requireNonNull(organizationId);
        Objects.requireNonNull(serviceId);
        Objects.requireNonNull(configurationId);
        Objects.requireNonNull(outcome);
        Objects.requireNonNull(outcome.kind());
        Integer status = outcome.statusCode();
        if (configurationRevision < 1 || outcome.responseTimeMs() < 0
                || (status != null && (status < 100 || status > 599))
                || !validClassification(outcome)) {
            throw new IllegalArgumentException("Invalid health check observation.");
        }
        outcome = new HealthCheckOutcome(outcome.kind(), status, outcome.responseTimeMs(), outcome.errorCategory(),
                outcome.errorMessage(), outcome.checkedAt().truncatedTo(ChronoUnit.MICROS));
    }

    private static boolean validClassification(HealthCheckOutcome outcome) {
        var category = outcome.errorCategory();
        if (outcome.success()) {
            return category == null && outcome.statusCode() != null;
        }
        if (category == null) return false;
        return switch (category) {
            case TIMEOUT -> outcome.kind() == HealthCheckOutcome.Kind.TARGET_FAILURE
                    || outcome.kind() == HealthCheckOutcome.Kind.INTERNAL_FAILURE;
            case CONNECTION_FAILURE, DNS_FAILURE, HTTP_ERROR, TLS_ERROR ->
                outcome.kind() == HealthCheckOutcome.Kind.TARGET_FAILURE;
            case INVALID_CONFIGURATION, CAPACITY_EXCEEDED, INTERNAL_ERROR ->
                outcome.kind() == HealthCheckOutcome.Kind.INTERNAL_FAILURE;
            case SECURITY_BLOCKED -> outcome.kind() == HealthCheckOutcome.Kind.SECURITY_REJECTED;
        };
    }
}
