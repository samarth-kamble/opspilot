package com.opspilot.incident.messaging;

import java.time.Instant;
import java.util.UUID;

import com.opspilot.incident.alert.service.AlertOpening.Level;
import com.opspilot.incident.alert.service.AlertOpening.Origin;

record AlertLifecycleEvent(UUID eventId, Type eventType, int schemaVersion, UUID organizationId,
                           Aggregate aggregateType, UUID aggregateId, Instant occurredAt, Payload payload) {
    enum Type { ALERT_OPENED, ALERT_RESOLVED }
    enum Aggregate { ALERT }
    enum OpeningType { SERVICE_DOWN, RECONCILED_DOWN, EXTERNAL_FIRING }
    enum ResolutionReason {
        SERVICE_RECOVERED, MONITORING_PAUSED, MONITORING_RECONFIGURED, SERVICE_DEACTIVATED,
        STATE_RECONCILED, EXTERNAL_RESOLVED, INTEGRATION_DISABLED
    }

    sealed interface Payload permits OpenedV1, ResolvedV1 {
        UUID alertId();
        UUID serviceId();
    }

    record OpenedV1(UUID alertId, UUID serviceId, Level severity, Origin source, Instant firstSeenAt,
                    String title, OpeningType openingType) implements Payload {}

    record ResolvedV1(UUID alertId, UUID serviceId, Level severity, Origin source, Instant firstSeenAt,
                      Instant lastSeenAt, Instant resolvedAt, ResolutionReason resolutionReason) implements Payload {}
}
