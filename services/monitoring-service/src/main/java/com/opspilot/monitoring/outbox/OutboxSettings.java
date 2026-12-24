package com.opspilot.monitoring.outbox;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("monitoring.outbox")
public record OutboxSettings(int batchSize, int leaseSeconds, int retryInitialMs, int retryMaxMs) {
    public OutboxSettings {
        if (batchSize < 1 || batchSize > 100 || leaseSeconds < 1 || leaseSeconds > 3600
                || retryInitialMs < 1 || retryMaxMs < retryInitialMs || retryMaxMs > 86_400_000) {
            throw new IllegalArgumentException("Invalid outbox processing limits");
        }
    }

    long retryDelayMs(int attempts) {
        if (attempts < 1) throw new IllegalArgumentException("Expected a claimed event");
        // The configured ceiling is reached in at most 27 doublings, even from 1 ms.
        return Math.min(retryMaxMs, (long) retryInitialMs << Math.min(27, attempts - 1));
    }
}
