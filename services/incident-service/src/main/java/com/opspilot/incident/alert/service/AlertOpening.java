package com.opspilot.incident.alert.service;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.opspilot.incident.incident.enums.Severity;

/** Internal input only. The future delivery adapter must authenticate the producer. */
public record AlertOpening(UUID eventId, UUID organizationId, UUID alertId, UUID serviceId,
                           Level severity, String title, Origin source, Instant occurredAt) {
    public enum Origin { HEALTH_CHECK, EXTERNAL_WEBHOOK }

    public enum Level {
        CRITICAL, HIGH, MEDIUM, LOW, INFO;

        Severity incidentSeverity() {
            return this == INFO ? Severity.LOW : Severity.valueOf(name());
        }
    }

    public AlertOpening {
        Objects.requireNonNull(eventId);
        Objects.requireNonNull(organizationId);
        Objects.requireNonNull(alertId);
        Objects.requireNonNull(serviceId);
        Objects.requireNonNull(severity);
        Objects.requireNonNull(source);
        Objects.requireNonNull(occurredAt);
        if (title == null || title.isBlank() || title.codePointCount(0, title.length()) > 200 || title.indexOf(0) >= 0) {
            throw new IllegalArgumentException("Invalid alert title.");
        }
    }
}
