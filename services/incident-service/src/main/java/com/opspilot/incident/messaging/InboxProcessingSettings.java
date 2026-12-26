package com.opspilot.incident.messaging;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("incident.inbox")
record InboxProcessingSettings(int pollMs, int batchSize, int retryInitialMs, int retryMaxMs, boolean quarantineEnabled, int quarantineAttempts) {
    InboxProcessingSettings {
        if (pollMs < 10 || pollMs > 60000 || batchSize < 1 || batchSize > 100
                || retryInitialMs < 1 || retryMaxMs < retryInitialMs || retryMaxMs > 86400000
                || quarantineAttempts < 1 || quarantineAttempts > 10000) {
            throw new IllegalArgumentException("Invalid Incident inbox processing limits");
        }
    }

    long retryDelay(int priorAttempts) {
        return Math.min(retryMaxMs, (long) retryInitialMs << Math.min(priorAttempts, 27));
    }
}
