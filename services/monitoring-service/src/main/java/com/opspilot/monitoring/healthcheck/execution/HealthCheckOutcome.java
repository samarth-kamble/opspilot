package com.opspilot.monitoring.healthcheck.execution;

import java.time.Instant;

public record HealthCheckOutcome(Kind kind, Integer statusCode, long responseTimeMs,
        ErrorCategory errorCategory, String errorMessage, Instant checkedAt) {
    public boolean success() {
        return kind == Kind.SUCCESS;
    }

    public enum Kind {
        SUCCESS, TARGET_FAILURE, SECURITY_REJECTED, INTERNAL_FAILURE
    }

    public enum ErrorCategory {
        TIMEOUT, CONNECTION_FAILURE, DNS_FAILURE, HTTP_ERROR, TLS_ERROR, SECURITY_BLOCKED,
        INVALID_CONFIGURATION, CAPACITY_EXCEEDED, INTERNAL_ERROR
    }
}
