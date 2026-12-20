package com.opspilot.monitoring.alert.api;

import java.time.Instant;
import java.util.UUID;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.opspilot.monitoring.alert.enums.*;
import com.opspilot.monitoring.healthtransition.enums.HealthTransitionEventType;

public final class AlertContracts {
    private AlertContracts() {}

    public record AlertView(UUID id, UUID serviceId, String serviceName, AlertSource source, AlertType alertType,
            String title, String description, AlertSeverity severity, AlertStatus status, long occurrenceCount,
            Instant firstSeenAt, Instant lastSeenAt, Instant createdAt, Instant updatedAt, Instant resolvedAt,
            AlertResolutionReason resolutionReason, boolean acknowledged, Instant acknowledgedAt, UUID acknowledgedBy) {}

    public record Opening(HealthTransitionEventType eventType, Instant observedAt) {}
    public record Detail(@JsonUnwrapped AlertView alert, Opening opening) {}
    public record Occurrence(UUID id, HealthTransitionEventType eventType, Instant observedAt, Integer httpStatusCode,
            String errorType) {}
    public record Filters(AlertStatus status, AlertSeverity severity, UUID serviceId, AlertSource source,
            Boolean acknowledged, Instant from, Instant to) {}
}
