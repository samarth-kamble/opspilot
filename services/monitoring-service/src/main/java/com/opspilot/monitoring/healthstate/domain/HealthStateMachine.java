package com.opspilot.monitoring.healthstate.domain;

import java.time.Instant;

import com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome;
import com.opspilot.monitoring.healthstate.enums.HealthStatus;

public final class HealthStateMachine {
    private HealthStateMachine() {
    }

    public record State(HealthStatus status, int failures, int successes,
            Instant lastCheckedAt, Instant lastSuccessAt, Instant lastFailureAt,
            Long lastResponseTimeMs, Instant statusChangedAt) {
    }

    public static State apply(State state, HealthCheckOutcome outcome, int failureThreshold, int recoveryThreshold) {
        if (failureThreshold < 1 || recoveryThreshold < 1) {
            throw new IllegalArgumentException("Health thresholds must be positive.");
        }
        if (state.status() == HealthStatus.PAUSED) {
            return state;
        }
        return switch (outcome.kind()) {
            case SUCCESS -> {
                int successes = increment(state.successes());
                HealthStatus status = state.status() == HealthStatus.DOWN && successes < recoveryThreshold
                        ? HealthStatus.DOWN : HealthStatus.HEALTHY;
                yield update(state, outcome, status, 0, successes, outcome.checkedAt(), state.lastFailureAt());
            }
            case TARGET_FAILURE -> {
                int failures = increment(state.failures());
                HealthStatus status = state.status() == HealthStatus.DOWN || failures >= failureThreshold
                        ? HealthStatus.DOWN : HealthStatus.DEGRADED;
                yield update(state, outcome, status, failures, 0, state.lastSuccessAt(), outcome.checkedAt());
            }
            case INTERNAL_FAILURE, SECURITY_REJECTED -> state;
        };
    }

    private static State update(State previous, HealthCheckOutcome outcome, HealthStatus status,
            int failures, int successes, Instant lastSuccess, Instant lastFailure) {
        Instant changedAt = previous.statusChangedAt();
        if (previous.status() != status && (changedAt == null || outcome.checkedAt().isAfter(changedAt))) {
            changedAt = outcome.checkedAt();
        }
        return new State(status, failures, successes, outcome.checkedAt(), lastSuccess, lastFailure,
                outcome.responseTimeMs(), changedAt);
    }

    private static int increment(int value) {
        return value == Integer.MAX_VALUE ? value : value + 1;
    }
}
