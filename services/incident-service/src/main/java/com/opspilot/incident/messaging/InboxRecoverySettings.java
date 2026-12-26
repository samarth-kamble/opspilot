package com.opspilot.incident.messaging;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.backoff.ExponentialBackOff;

@ConfigurationProperties("incident.kafka.recovery")
record InboxRecoverySettings(String deadLetterTopic, int maxAttempts, long initialDelayMs, long maxDelayMs) {
    InboxRecoverySettings {
        if (deadLetterTopic == null || !deadLetterTopic.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,248}")
                || maxAttempts < 1 || maxAttempts > 3 || initialDelayMs < 1 || maxDelayMs < initialDelayMs
                || maxDelayMs > 5000) throw new IllegalArgumentException("Invalid inbox recovery settings");
    }

    ExponentialBackOff backoff() {
        var backoff = new ExponentialBackOff(initialDelayMs, 2);
        backoff.setMaxInterval(maxDelayMs);
        backoff.setMaxAttempts(maxAttempts - 1L);
        backoff.setJitter(0);
        return backoff;
    }
}
