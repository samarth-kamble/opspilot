package com.opspilot.monitoring.outbox;

import java.time.Instant;
import java.util.UUID;

import com.opspilot.monitoring.alert.enums.AlertResolutionReason;
import com.opspilot.monitoring.alert.enums.AlertSeverity;
import com.opspilot.monitoring.alert.enums.AlertSource;
import com.opspilot.monitoring.healthtransition.enums.HealthTransitionEventType;

/** Internal integration contract. The aggregate is one episode, independent of its fingerprint. */
public record AlertEvent(UUID eventId, Type eventType, int schemaVersion, UUID organizationId,
                         Aggregate aggregateType, UUID aggregateId, Instant occurredAt, Payload payload) {
    public enum Type { ALERT_OPENED, ALERT_RESOLVED }
    public enum Aggregate { ALERT }

    public sealed interface Payload permits OpenedV1, ResolvedV1 {
        UUID serviceId();
    }

    public record OpenedV1(UUID alertId, UUID serviceId, AlertSeverity severity, AlertSource source,
                           String title, Instant firstSeenAt, HealthTransitionEventType openingType) implements Payload {
        @Override public String toString() { return "OpenedV1[redacted]"; }
    }

    public record ResolvedV1(UUID alertId, UUID serviceId, AlertSeverity severity, AlertSource source,
                             Instant firstSeenAt, Instant lastSeenAt, Instant resolvedAt,
                             AlertResolutionReason resolutionReason) implements Payload {}
}
