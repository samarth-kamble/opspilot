package com.opspilot.monitoring.outbox;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@EnableConfigurationProperties(OutboxSettings.class)
public class OutboxProcessing {
    public record Claim(AlertEvent event, UUID owner, long fencingToken, int attempts,
                        Instant leaseExpiresAt, boolean reclaimed) {}

    public enum Failure { TIMEOUT, UNAVAILABLE, REJECTED, SERIALIZATION, UNKNOWN }

    private static final String OWNED = """
            event_id = ? AND publication_status = 'PENDING' AND lease_owner = ?
            AND fencing_token = ? AND lease_expires_at > clock_timestamp()
            """;
    private final JdbcTemplate db;
    private final AlertOutboxRepository repository;
    private final OutboxSettings settings;
    private final TransactionTemplate tx;
    private final MeterRegistry metrics;

    public OutboxProcessing(JdbcTemplate db, AlertOutboxRepository repository, OutboxSettings settings,
                            PlatformTransactionManager manager, MeterRegistry metrics) {
        this.db = db;
        this.repository = repository;
        this.settings = settings;
        this.metrics = metrics;
        tx = new TransactionTemplate(manager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.setTimeout(5);
    }

    public List<Claim> claim(UUID owner) {
        return claim(owner, settings.batchSize());
    }

    public List<Claim> claim(UUID owner, int capacity) {
        validateOwner(owner);
        if (capacity < 1 || capacity > 100) throw new IllegalArgumentException("Invalid outbox capacity");
        List<Claim> claims = tx.execute(status -> db.query("""
                WITH candidates AS MATERIALIZED (
                    SELECT e.event_id, e.lease_owner IS NOT NULL AS reclaimed,
                           GREATEST(e.next_attempt_at, COALESCE(e.lease_expires_at, e.next_attempt_at)) AS due_at
                    FROM alert_outbox e
                    WHERE e.publication_status = 'PENDING'
                      AND GREATEST(e.next_attempt_at, COALESCE(e.lease_expires_at, e.next_attempt_at)) <= statement_timestamp()
                      AND e.fencing_token < 9223372036854775807
                      AND (e.event_type = 'ALERT_OPENED' OR NOT EXISTS (
                          SELECT 1 FROM alert_outbox opening
                          WHERE opening.organization_id = e.organization_id AND opening.aggregate_id = e.aggregate_id
                            AND opening.event_type = 'ALERT_OPENED' AND opening.publication_status = 'PENDING'
                      ))
                    ORDER BY due_at, e.created_at, e.event_id
                    LIMIT ? FOR UPDATE OF e SKIP LOCKED
                ), claimed AS (
                    UPDATE alert_outbox e
                    SET lease_owner = ?, lease_expires_at = clock_timestamp() + make_interval(secs => ?),
                        fencing_token = e.fencing_token + 1,
                        attempts = least(e.attempts::bigint + 1, 2147483647)
                    FROM candidates c WHERE e.event_id = c.event_id
                    RETURNING e.*, c.reclaimed, c.due_at
                )
                SELECT * FROM claimed ORDER BY due_at, created_at, event_id
                """, (row, index) -> new Claim(repository.readEvent(row), row.getObject("lease_owner", UUID.class),
                row.getLong("fencing_token"), row.getInt("attempts"),
                row.getObject("lease_expires_at", OffsetDateTime.class).toInstant(), row.getBoolean("reclaimed")),
                Math.min(capacity, settings.batchSize()), owner, settings.leaseSeconds()));
        metrics.counter("monitoring.outbox.claimed").increment(claims.size());
        metrics.counter("monitoring.outbox.reclaimed").increment(claims.stream().filter(Claim::reclaimed).count());
        return List.copyOf(claims);
    }

    public boolean hasPublicationTime(Claim claim, long requiredMs) {
        return Boolean.TRUE.equals(tx.execute(status -> db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM alert_outbox WHERE
                """ + OWNED + """
                AND lease_expires_at > clock_timestamp() + ? * interval '1 millisecond')
                """, Boolean.class, claim.event().eventId(), claim.owner(), claim.fencingToken(), requiredMs)));
    }

    /** Call only after the external publisher confirms success. */
    public boolean complete(UUID eventId, UUID owner, long fence) {
        return finish(eventId, owner, fence, null);
    }

    public boolean fail(UUID eventId, UUID owner, long fence, Failure failure) {
        return finish(eventId, owner, fence, Objects.requireNonNull(failure));
    }

    private boolean finish(UUID eventId, UUID owner, long fence, Failure failure) {
        validateOwner(owner);
        if (eventId == null || fence < 1) throw new IllegalArgumentException("Invalid outbox claim");
        boolean changed = tx.execute(status -> {
            // Recheck time in the UPDATE after any wait for the row lock. Never trust caller-supplied attempts.
            var attempts = db.queryForList("SELECT attempts FROM alert_outbox WHERE " + OWNED + " FOR UPDATE",
                    Integer.class, eventId, owner, fence);
            if (attempts.isEmpty()) return false;
            if (failure == null) {
                return db.update("""
                        UPDATE alert_outbox SET publication_status = 'PUBLISHED', published_at = clock_timestamp(),
                            failure_category = NULL, lease_owner = NULL, lease_expires_at = NULL
                        WHERE
                        """ + OWNED, eventId, owner, fence) == 1;
            }
            return db.update("""
                    UPDATE alert_outbox SET failure_category = ?,
                        next_attempt_at = clock_timestamp() + ? * interval '1 millisecond',
                        lease_owner = NULL, lease_expires_at = NULL
                    WHERE
                    """ + OWNED, failure.name(), settings.retryDelayMs(attempts.getFirst()), eventId, owner, fence) == 1;
        });
        String outcome = failure == null ? "completed" : "retries";
        metrics.counter("monitoring.outbox." + (changed ? outcome : "stale")).increment();
        return changed;
    }

    private static void validateOwner(UUID owner) {
        if (owner == null || owner.equals(new UUID(0, 0))) throw new IllegalArgumentException("Invalid outbox worker");
    }
}
