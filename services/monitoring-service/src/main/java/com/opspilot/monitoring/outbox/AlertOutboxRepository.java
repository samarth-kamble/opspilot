package com.opspilot.monitoring.outbox;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

@Repository
public class AlertOutboxRepository {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    public AlertOutboxRepository(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    void append(AlertEvent event) {
        db.update("""
                insert into alert_outbox (event_id, organization_id, service_id, aggregate_type, aggregate_id,
                                          event_type, schema_version, occurred_at, payload)
                values (?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb))
                on conflict (organization_id, aggregate_id, event_type) do nothing
                """, event.eventId(), event.organizationId(), event.payload().serviceId(), event.aggregateType().name(),
                event.aggregateId(), event.eventType().name(), event.schemaVersion(),
                event.occurredAt().atOffset(ZoneOffset.UTC), json.writeValueAsString(event.payload()));
    }

    AlertEvent readEvent(ResultSet row) throws SQLException {
        var type = AlertEvent.Type.valueOf(row.getString("event_type"));
        int version = row.getInt("schema_version");
        if (version != 1) throw new IllegalStateException("Unsupported alert event version.");
        AlertEvent.Payload payload = switch (type) {
            case ALERT_OPENED -> json.readValue(row.getString("payload"), AlertEvent.OpenedV1.class);
            case ALERT_RESOLVED -> json.readValue(row.getString("payload"), AlertEvent.ResolvedV1.class);
        };
        return new AlertEvent(row.getObject("event_id", UUID.class), type, version,
                row.getObject("organization_id", UUID.class), AlertEvent.Aggregate.valueOf(row.getString("aggregate_type")),
                row.getObject("aggregate_id", UUID.class), row.getObject("occurred_at", OffsetDateTime.class).toInstant(), payload);
    }

    public record Pending(AlertEvent event, Instant createdAt, int attempts, Instant nextAttemptAt,
                          String failureCategory) {}

    /** Internal cross-tenant inspection only. This does not claim work or establish commit order. */
    public List<Pending> pending(int limit) {
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Limit must be between 1 and 100.");
        return db.query("""
                select event_id, event_type, schema_version, organization_id, aggregate_type, aggregate_id,
                       occurred_at, payload, created_at, attempts, next_attempt_at, failure_category
                from alert_outbox
                where publication_status = 'PENDING' and next_attempt_at <= statement_timestamp()
                order by next_attempt_at, created_at, event_id limit ?
                """, (row, index) -> new Pending(readEvent(row), row.getObject("created_at", OffsetDateTime.class).toInstant(),
                    row.getInt("attempts"), row.getObject("next_attempt_at", OffsetDateTime.class).toInstant(),
                    row.getString("failure_category")), limit);
    }
}
