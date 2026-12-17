package com.opspilot.monitoring.healthcheck.scheduling;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.opspilot.monitoring.healthcheck.enums.HealthCheckMethod;
import com.opspilot.monitoring.healthcheck.execution.HttpHealthCheckExecutor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.transaction.annotation.Propagation.MANDATORY;

@Repository
public class HealthCheckLeases {
    // The HTTP deadline is at most 30 seconds. Leave 15 seconds for dispatch and completion.
    private static final int LEASE_SECONDS = 45;
    private static final String OWNED = """
            id = :config AND organization_id = :tenant AND service_id = :service
            AND lease_owner = :owner AND active_execution_id = :execution
            AND fencing_token = :fence AND revision = :revision AND is_enabled
            AND lease_expires_at > clock_timestamp()
            """;

    private final JdbcClient jdbc;

    public HealthCheckLeases(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Claim(UUID organizationId, UUID serviceId, UUID configurationId, long revision,
            UUID owner, UUID executionId, long fence, Instant claimedAt, Instant dueAt, boolean reclaimed,
            HttpHealthCheckExecutor.Request request) {
    }

    @Transactional(timeout = 5)
    public List<Claim> claim(UUID owner, int available) {
        if (available < 1 || available > HttpHealthCheckExecutor.MAX_IN_FLIGHT) {
            throw new IllegalArgumentException("Invalid health check claim capacity");
        }
        var candidates = jdbc.sql("""
                SELECT c.id FROM health_check_configs c
                JOIN services s ON s.organization_id = c.organization_id AND s.id = c.service_id
                WHERE s.is_active AND c.is_enabled AND c.next_check_at IS NOT NULL
                  AND GREATEST(c.next_check_at, COALESCE(c.lease_expires_at, c.next_check_at)) <= statement_timestamp()
                  AND c.fencing_token < 9223372036854775807
                ORDER BY GREATEST(c.next_check_at, COALESCE(c.lease_expires_at, c.next_check_at)), c.id
                LIMIT :limit FOR UPDATE OF s SKIP LOCKED
                """).param("limit", available).query(UUID.class).list();

        List<Claim> claims = new ArrayList<>(candidates.size());
        for (UUID candidate : candidates) {
            // Recheck in a fresh READ COMMITTED statement after acquiring the service lock.
            jdbc.sql("""
                    WITH snapshot AS (
                        SELECT c.id, c.lease_owner IS NOT NULL AS reclaimed, clock_timestamp() AS claimed_at
                        FROM health_check_configs c
                        JOIN services s ON s.organization_id = c.organization_id AND s.id = c.service_id
                        WHERE c.id = :id AND s.is_active AND c.is_enabled AND c.next_check_at IS NOT NULL
                          AND GREATEST(c.next_check_at, COALESCE(c.lease_expires_at, c.next_check_at)) <= statement_timestamp()
                          AND c.fencing_token < 9223372036854775807
                    )
                    UPDATE health_check_configs c SET lease_owner = :owner, active_execution_id = :execution,
                        fencing_token = fencing_token + 1,
                        lease_expires_at = snapshot.claimed_at + make_interval(secs => :seconds)
                    FROM snapshot WHERE c.id = snapshot.id
                    RETURNING c.*, snapshot.reclaimed, snapshot.claimed_at
                    """)
                    .param("id", candidate).param("owner", owner).param("execution", UUID.randomUUID())
                    .param("seconds", LEASE_SECONDS)
                    .query((row, number) -> new Claim(row.getObject("organization_id", UUID.class),
                            row.getObject("service_id", UUID.class), row.getObject("id", UUID.class),
                            row.getLong("revision"), owner, row.getObject("active_execution_id", UUID.class),
                            row.getLong("fencing_token"), row.getObject("claimed_at", OffsetDateTime.class).toInstant(),
                            row.getObject("next_check_at", OffsetDateTime.class).toInstant(), row.getBoolean("reclaimed"),
                            new HttpHealthCheckExecutor.Request(row.getString("endpoint_url"),
                                    HealthCheckMethod.valueOf(row.getString("method")), row.getInt("expected_status_min"),
                                    row.getInt("expected_status_max"), row.getInt("timeout_ms"))))
                    .optional().ifPresent(claims::add);
        }
        return List.copyOf(claims);
    }

    @Transactional(propagation = MANDATORY)
    public boolean owns(Claim claim) {
        return ownership("SELECT EXISTS (SELECT 1 FROM health_check_configs WHERE " + OWNED + ")", claim)
                .query(Boolean.class).single();
    }

    @Transactional(propagation = MANDATORY)
    public void finish(Claim claim) {
        int updated = ownership("""
                UPDATE health_check_configs
                SET lease_owner = NULL, lease_expires_at = NULL, active_execution_id = NULL,
                    next_check_at = clock_timestamp() + make_interval(secs => interval_seconds)
                WHERE
                """ + OWNED, claim).update();
        if (updated != 1) {
            // An elapsed lease rolls back any history and state writes from this transaction.
            throw new LeaseExpiredException();
        }
    }

    @Transactional(propagation = MANDATORY)
    public boolean hasBeenClaimed(UUID configurationId) {
        return jdbc.sql("SELECT fencing_token > 0 FROM health_check_configs WHERE id = :id")
                .param("id", configurationId).query(Boolean.class).single();
    }

    @Transactional(timeout = 5)
    public int prune(Duration retention, int batchSize) {
        if (batchSize < 1 || batchSize > 1000 || retention.toDays() < 1 || retention.toDays() > 365) {
            throw new IllegalArgumentException("Invalid health check retention settings");
        }
        return jdbc.sql("""
                WITH expired AS (
                    SELECT id FROM health_check_results
                    WHERE checked_at < statement_timestamp() - make_interval(secs => :seconds)
                    ORDER BY checked_at, id LIMIT :batch FOR UPDATE SKIP LOCKED
                )
                DELETE FROM health_check_results r USING expired WHERE r.id = expired.id
                """).param("seconds", retention.toSeconds()).param("batch", batchSize).update();
    }

    private JdbcClient.StatementSpec ownership(String sql, Claim claim) {
        return jdbc.sql(sql).param("config", claim.configurationId()).param("tenant", claim.organizationId())
                .param("service", claim.serviceId()).param("revision", claim.revision()).param("owner", claim.owner())
                .param("execution", claim.executionId()).param("fence", claim.fence());
    }

    public static final class LeaseExpiredException extends RuntimeException {
        private LeaseExpiredException() {
            super("Health check lease expired during completion");
        }
    }
}
