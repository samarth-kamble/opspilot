package com.opspilot.incident.messaging;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class AlertEventInbox {
    public record Receipt(UUID eventId, UUID organizationId, UUID serviceId, UUID alertId,
                          String envelope, Instant occurredAt, Instant receivedAt,
                          String topic, int partition, long offset) {}

    enum Outcome { INSERTED, DUPLICATE }

    private final JdbcTemplate db;
    private final TransactionTemplate transaction;

    public AlertEventInbox(JdbcTemplate db, PlatformTransactionManager manager) {
        this.db = db;
        this.transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transaction.setTimeout(5);
    }

    Outcome ingest(AlertLifecycleDecoder.Validated validated, String topic, int partition, long offset) {
        var event = validated.event();
        return transaction.execute(status -> {
            int inserted = db.update("""
                    INSERT INTO alert_event_inbox(event_id, organization_id, service_id, alert_id, event_type,
                        schema_version, event_envelope, occurred_at, kafka_topic, kafka_partition, kafka_offset)
                    VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?)
                    ON CONFLICT (event_id) DO NOTHING
                    """, event.eventId(), event.organizationId(), event.payload().serviceId(), event.aggregateId(),
                    event.eventType().name(), event.schemaVersion(), validated.envelope(),
                    event.occurredAt().atOffset(ZoneOffset.UTC), topic, partition, offset);
            if (inserted == 1) return Outcome.INSERTED;

            // At READ COMMITTED this new statement sees the winner of a concurrent insert.
            Boolean identical = db.queryForObject("""
                    SELECT event_envelope = CAST(? AS jsonb) FROM alert_event_inbox WHERE event_id = ?
                    """, Boolean.class, validated.envelope(), event.eventId());
            if (!Boolean.TRUE.equals(identical)) {
                throw new InboxDeliveryFailure(InboxDeliveryFailure.Category.ID_CONFLICT);
            }
            return Outcome.DUPLICATE;
        });
    }

    public List<Receipt> pending(UUID organizationId, int limit) {
        if (organizationId == null || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("Invalid tenant or inbox batch limit");
        }
        return List.copyOf(db.query("""
                SELECT event_id, organization_id, service_id, alert_id, event_envelope, occurred_at, received_at,
                    kafka_topic, kafka_partition, kafka_offset
                FROM alert_event_inbox
                WHERE organization_id = ? AND processing_status = 'PENDING'
                ORDER BY received_at, event_id LIMIT ?
                """, (row, index) -> new Receipt(row.getObject("event_id", UUID.class),
                row.getObject("organization_id", UUID.class), row.getObject("service_id", UUID.class),
                row.getObject("alert_id", UUID.class), row.getString("event_envelope"),
                row.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                row.getObject("received_at", OffsetDateTime.class).toInstant(),
                row.getString("kafka_topic"), row.getInt("kafka_partition"), row.getLong("kafka_offset")),
                organizationId, limit));
    }
}
