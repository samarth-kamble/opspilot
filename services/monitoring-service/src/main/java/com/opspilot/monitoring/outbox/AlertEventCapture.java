package com.opspilot.monitoring.outbox;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.opspilot.monitoring.alert.enums.AlertResolutionReason;
import com.opspilot.monitoring.alert.enums.AlertSeverity;
import com.opspilot.monitoring.alert.enums.AlertSource;
import com.opspilot.monitoring.healthtransition.enums.HealthTransitionEventType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class AlertEventCapture {
    private final JdbcTemplate db;
    private final AlertOutboxRepository outbox;

    public AlertEventCapture(JdbcTemplate db, AlertOutboxRepository outbox) {
        this.db = db;
        this.outbox = outbox;
    }

    // Read our own write, including PostgreSQL timestamp precision and reconciliation corrections.
    @Transactional(propagation = Propagation.MANDATORY)
    public void capture(UUID alertId, AlertEvent.Type type) {
        var event = db.queryForObject("""
                select a.organization_id, a.service_id, a.severity, a.source, a.title, a.first_seen_at,
                       a.last_seen_at, a.resolved_at, a.resolution_reason, opening.event_type as opening_type
                from alerts a left join health_transition_events opening on opening.id = a.opening_event_id
                where a.id = ? and a.status = ?
                """, (row, index) -> {
            var tenant = row.getObject("organization_id", UUID.class);
            var service = row.getObject("service_id", UUID.class);
            var severity = AlertSeverity.valueOf(row.getString("severity"));
            var source = AlertSource.valueOf(row.getString("source"));
            var first = row.getObject("first_seen_at", OffsetDateTime.class).toInstant();
            if (type == AlertEvent.Type.ALERT_OPENED) {
                var payload = new AlertEvent.OpenedV1(alertId, service, severity, source, row.getString("title"),
                        first, HealthTransitionEventType.valueOf(row.getString("opening_type")));
                return new AlertEvent(UUID.randomUUID(), type, 1, tenant, AlertEvent.Aggregate.ALERT, alertId, first, payload);
            }
            var resolved = row.getObject("resolved_at", OffsetDateTime.class).toInstant();
            var payload = new AlertEvent.ResolvedV1(alertId, service, severity, source, first,
                    row.getObject("last_seen_at", OffsetDateTime.class).toInstant(), resolved,
                    AlertResolutionReason.valueOf(row.getString("resolution_reason")));
            return new AlertEvent(UUID.randomUUID(), type, 1, tenant, AlertEvent.Aggregate.ALERT, alertId, resolved, payload);
        }, alertId, type == AlertEvent.Type.ALERT_OPENED ? "FIRING" : "RESOLVED");
        outbox.append(event);
    }
}
