package com.opspilot.incident.messaging;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;

import com.opspilot.incident.IncidentPostgresTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.*;

class InboxBusinessProcessorTests extends IncidentPostgresTest {
    @Autowired InboxBusinessProcessor processor;
    @Autowired AlertLifecycleDecoder decoder;
    @Autowired AlertEventInbox inbox;
    @Autowired JdbcTemplate db;
    @Autowired DataSource dataSource;
    @Autowired org.springframework.transaction.support.TransactionTemplate transaction;
    @Autowired ApplicationContext context;

    @Autowired com.opspilot.resilience.OperationalSamples samples;
    @Autowired io.micrometer.core.instrument.MeterRegistry metrics;

    @Test
    void quarantinesAfterThresholdBlocksResolutionAndAuditsOneConcurrentRequeue() throws Exception {
        var guarded = new InboxBusinessProcessor(db, decoder,
                context.getBean(com.opspilot.incident.alert.service.AlertCorrelation.class),
                context.getBean(com.opspilot.incident.alert.repository.IncidentAlertRepository.class),
                context.getBean(com.opspilot.incident.incident.repository.IncidentRepository.class),
                context.getBean(com.opspilot.incident.timeline.repository.TimelineEntryRepository.class),
                new InboxProcessingSettings(1000, 25, 1000, 60000, true, 2), metrics,
                context.getBean(org.springframework.transaction.PlatformTransactionManager.class));
        UUID episode = UUID.randomUUID();
        UUID opening = ingest(tenant, service, episode, true, "HIGH");
        UUID resolution = ingest(tenant, service, episode, false, "SERVICE_RECOVERED");
        UUID unrelated = ingest(tenant, UUID.randomUUID(), UUID.randomUUID(), true, "LOW");
        db.execute("ALTER TABLE alert_event_inbox ADD CONSTRAINT test_quarantine_failure CHECK "
                + "(event_id <> '" + opening + "' OR processing_status <> 'PROCESSED')");
        try {
            while (guarded.processOne()) { }
            assertThat(state(opening)).isEqualTo("PENDING");
            assertThat(state(resolution)).isEqualTo("PENDING");
            assertThat(state(unrelated)).isEqualTo("PROCESSED");
            makeDue(opening);
            while (guarded.processOne()) { }
            assertThat(state(opening)).isEqualTo("QUARANTINED");
            assertThat(state(resolution)).isEqualTo("PENDING");
            assertThat(severity()).containsExactly("LOW");
            samples.refresh();
            assertThat(metrics.get("incident.inbox.quarantine.backlog").gauge().value()).isEqualTo(1);
            assertThat(metrics.get("incident.inbox.processing.retry.backlog").gauge().value()).isZero();
        } finally {
            db.execute("ALTER TABLE alert_event_inbox DROP CONSTRAINT test_quarantine_failure");
        }
        var stamp = db.queryForObject("SELECT quarantined_at FROM alert_event_inbox WHERE event_id=?",
                java.time.OffsetDateTime.class, opening);
        assertThat(requeue(opening, UUID.randomUUID(), stamp)).isFalse();
        assertThat(requeue(opening, tenant, stamp.minusSeconds(1))).isFalse();
        assertThat(db.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM pg_proc p, LATERAL aclexplode(p.proacl) a
                    WHERE p.oid='requeue_quarantined_alert_event(uuid,uuid,text,timestamptz,text)'::regprocedure
                        AND a.grantee=0 AND a.privilege_type='EXECUTE')
                """, Boolean.class)).isFalse();
        try (var operators = Executors.newFixedThreadPool(2)) {
            var first = operators.submit(() -> requeue(opening, tenant, stamp));
            var second = operators.submit(() -> requeue(opening, tenant, stamp));
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(state(opening)).isEqualTo("PENDING");
        assertThat(db.queryForObject("SELECT attempts FROM alert_event_inbox WHERE event_id=?", Integer.class, opening))
                .isZero();
        assertThat(db.queryForList("""
                SELECT action FROM alert_event_inbox_recovery_audit WHERE event_id=? ORDER BY audit_id
                """, String.class, opening)).containsExactly("QUARANTINED", "REQUEUED");
        assertThat(db.queryForMap("""
                SELECT operator_reason, database_actor::text, attempts FROM alert_event_inbox_recovery_audit
                WHERE event_id=? AND action='REQUEUED'
                """, opening)).containsEntry("operator_reason", "Corrected processing dependency")
                .containsEntry("database_actor", db.queryForObject("SELECT session_user", String.class))
                .containsEntry("attempts", 2);
        drain();
        assertThat(disposition(opening)).isEqualTo("CREATED");
        assertThat(disposition(resolution)).isEqualTo("RESOLUTION_RECORDED");
        assertThat(requeue(opening, tenant, stamp)).isFalse();
        assertThatThrownBy(() -> db.update("UPDATE alert_event_inbox SET attempts=0 WHERE event_id=?", opening))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    private boolean requeue(UUID event, UUID organization, java.time.OffsetDateTime stamp) {
        return Boolean.TRUE.equals(db.queryForObject(
                "SELECT requeue_quarantined_alert_event(?, ?, 'QUARANTINED', ?, ?)", Boolean.class,
                event, organization, stamp, "Corrected processing dependency"));
    }

    private String state(UUID event) {
        return db.queryForObject("SELECT processing_status FROM alert_event_inbox WHERE event_id=?", String.class, event);
    }

    private void makeDue(UUID event) {
        db.update("UPDATE alert_event_inbox SET next_attempt_at=clock_timestamp() WHERE event_id=?", event);
    }

    private final UUID tenant = UUID.randomUUID();
    private final UUID service = UUID.randomUUID();
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void manualAssociationWinningTheUniqueRaceRollsBackTheEmptyAutomaticIncident() throws Exception {
        UUID episode = UUID.randomUUID();
        UUID manual = UUID.randomUUID();
        db.update("""
                INSERT INTO incidents(id,organization_id,title,severity,status,source,opened_at)
                VALUES (?,?,'Manual','LOW','OPEN','MANUAL',clock_timestamp())
                """, manual, tenant);
        UUID opening = ingest(tenant, service, episode, true, "CRITICAL");
        try (var workers = Executors.newSingleThreadExecutor()) {
            var competing = transaction.execute(status -> {
                db.queryForObject("SELECT id FROM incidents WHERE id=? FOR UPDATE", UUID.class, manual);
                db.update("""
                        INSERT INTO incident_alerts(id,organization_id,incident_id,alert_id,service_id,linked_at)
                        VALUES (gen_random_uuid(),?,?,?,?,clock_timestamp())
                        """, tenant, manual, episode, service);
                var running = workers.submit(processor::processOne);
                awaitDatabaseLock("insert into incident_alerts");
                return running;
            });
            assertThat(competing.get(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(disposition(opening)).isNull();
        db.update("UPDATE alert_event_inbox SET next_attempt_at=clock_timestamp() WHERE event_id=?", opening);
        drain();
        assertThat(disposition(opening)).isEqualTo("ALREADY_LINKED");
        assertThat(severity()).containsExactly("LOW");
        assertThat(timeline("INCIDENT_CREATED")).isEmpty();
        assertThat(db.queryForObject("SELECT incident_id FROM incident_alerts WHERE alert_id=?",
                UUID.class, episode)).isEqualTo(manual);
    }

    @Test
    void incidentResolutionWinningTheRowLockCreatesANewActiveGroupForNextEpisode() throws Exception {
        ingest(tenant, service, UUID.randomUUID(), true, "HIGH");
        drain();
        UUID next = ingest(tenant, service, UUID.randomUUID(), true, "LOW");
        try (var workers = Executors.newSingleThreadExecutor()) {
            var competing = transaction.execute(status -> {
                db.update("""
                        UPDATE incidents SET status='RESOLVED',resolved_at=clock_timestamp(),
                            resolution_summary='Closed by operator' WHERE organization_id=?
                        """, tenant);
                var running = workers.submit(processor::processOne);
                awaitDatabaseLock("for no key update", "for update");
                return running;
            });
            assertThat(competing.get(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(disposition(next)).isEqualTo("CREATED");
        assertThat(db.queryForList("SELECT status FROM incidents WHERE organization_id=?", String.class, tenant))
                .containsExactlyInAnyOrder("OPEN", "RESOLVED");
        assertThat(timeline("ALERT_LINKED")).hasSize(2);
    }

    private void awaitDatabaseLock(String primary, String... alternative) {
        String other = alternative.length == 0 ? primary : alternative[0];
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (true) {
            db.execute("SELECT pg_stat_clear_snapshot()");
            if (Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM pg_stat_activity
                    WHERE pid <> pg_backend_pid() AND wait_event_type='Lock'
                      AND (lower(query) LIKE ? OR lower(query) LIKE ?))
                """, Boolean.class, "%" + primary + "%", "%" + other + "%"))) return;
            assertThat(System.nanoTime()).as("competing processor reached database lock").isLessThan(deadline);
            try {
                Thread.sleep(20);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while observing test lock", interrupted);
            }
        }
    }

    @Test
    void groupsOnlyWithinTenantAndServiceAndEscalatesWithoutDowngrading() throws Exception {
        UUID episode = UUID.randomUUID();
        var first = ingest(tenant, service, episode, true, "INFO");
        assertThat(context.getBeansOfType(InboxProcessorScheduler.class)).isEmpty();
        assertThat(disposition(first)).isNull();
        drain();
        assertThat(disposition(first)).isEqualTo("CREATED");
        assertThat(severity()).containsExactly("LOW");

        var high = ingest(tenant, service, UUID.randomUUID(), true, "HIGH");
        var low = ingest(tenant, service, UUID.randomUUID(), true, "LOW");
        var duplicateEpisode = ingest(tenant, service, episode, true, "CRITICAL");
        var otherService = ingest(tenant, UUID.randomUUID(), UUID.randomUUID(), true, "MEDIUM");
        var otherTenant = ingest(UUID.randomUUID(), service, UUID.randomUUID(), true, "HIGH");
        drain();
        assertThat(disposition(high)).isEqualTo("REUSED");
        assertThat(disposition(low)).isEqualTo("REUSED");
        assertThat(disposition(duplicateEpisode)).isEqualTo("ALREADY_LINKED");
        assertThat(disposition(otherService)).isEqualTo("CREATED");
        assertThat(disposition(otherTenant)).isEqualTo("CREATED");
        assertThat(severity()).containsExactlyInAnyOrder("HIGH", "MEDIUM");
        assertThat(timeline("SEVERITY_CHANGED")).hasSize(1);
        assertThat(timeline("ALERT_LINKED")).hasSize(4);
        assertThat(timeline("ALERT_LINKED").getFirst()).contains("SERVICE_DOWN");
    }

    @Test
    void recordsDistinctResolutionReasonsAndNeverClosesIncidents() throws Exception {
        UUID recovery = UUID.randomUUID();
        UUID retirement = UUID.randomUUID();
        UUID external = UUID.randomUUID();
        var resolvedFirst = ingest(tenant, service, recovery, false, "SERVICE_RECOVERED");
        ingest(tenant, service, recovery, true, "HIGH");
        ingest(tenant, service, retirement, true, "HIGH");
        ingest(tenant, service, external, true, "HIGH");
        ingest(tenant, service, retirement, false, "MONITORING_PAUSED");
        ingest(tenant, service, external, false, "EXTERNAL_RESOLVED");
        drain();
        assertThat(disposition(resolvedFirst)).isEqualTo("RESOLUTION_RECORDED");
        assertThat(timeline("ALERT_RESOLUTION_RECORDED")).hasSize(3)
                .anyMatch(message -> message.contains("Verified service recovery (SERVICE_RECOVERED)"))
                .anyMatch(message -> message.contains("Administrative alert retirement (MONITORING_PAUSED)"))
                .anyMatch(message -> message.contains("External producer resolution (EXTERNAL_RESOLVED)"));
        var duplicate = ingest(tenant, service, recovery, false, "SERVICE_RECOVERED");
        drain();
        assertThat(disposition(duplicate)).isEqualTo("RESOLUTION_DUPLICATE");
        assertThat(timeline("ALERT_RESOLUTION_RECORDED")).hasSize(3);
        assertThat(db.queryForList("SELECT status FROM incidents WHERE organization_id=?", String.class, tenant))
                .containsExactly("OPEN");
    }

    @Test
    void unmatchedResolutionStaysHistoricalAndClosedGroupDoesNotReopen() throws Exception {
        UUID episode = UUID.randomUUID();
        var historical = ingest(tenant, service, episode, false, "STATE_RECONCILED");
        drain();
        assertThat(disposition(historical)).isEqualTo("RESOLUTION_UNMATCHED");
        assertThat(severity()).isEmpty();
        ingest(tenant, service, episode, true, "HIGH");
        drain();
        assertThat(timeline("ALERT_RESOLUTION_RECORDED")).isEmpty();
        db.update("""
                UPDATE incidents SET status='RESOLVED', resolved_at=clock_timestamp(),
                    resolution_summary='Closed by operator' WHERE organization_id=?
                """, tenant);
        var repeated = ingest(tenant, service, episode, true, "HIGH");
        var next = ingest(tenant, service, UUID.randomUUID(), true, "MEDIUM");
        drain();
        assertThat(disposition(repeated)).isEqualTo("ALREADY_LINKED");
        assertThat(disposition(next)).isEqualTo("CREATED");
        assertThat(db.queryForList("SELECT status FROM incidents WHERE organization_id=?", String.class, tenant))
                .containsExactlyInAnyOrder("RESOLVED", "OPEN");
    }

    @Test
    void failedCompletionRollsBackEffectsAndBackoffAllowsUnrelatedWork() throws Exception {
        UUID failed = ingest(tenant, service, UUID.randomUUID(), true, "HIGH");
        UUID otherTenant = UUID.randomUUID();
        UUID unrelated = ingest(otherTenant, service, UUID.randomUUID(), true, "LOW");
        db.execute("ALTER TABLE alert_event_inbox ADD CONSTRAINT test_business_completion CHECK "
                + "(event_id <> '" + failed + "' OR processing_status <> 'PROCESSED')");
        try {
            drain();
            assertThat(disposition(failed)).isNull();
            assertThat(severity()).isEmpty();
            assertThat(timeline("ALERT_LINKED")).isEmpty();
            assertThat(db.queryForObject("""
                    SELECT attempts > 0 AND failure_category IS NOT NULL AND next_attempt_at > received_at
                    FROM alert_event_inbox WHERE event_id=?
                    """, Boolean.class, failed)).isTrue();
            assertThat(disposition(unrelated)).isEqualTo("CREATED");
        } finally {
            db.execute("ALTER TABLE alert_event_inbox DROP CONSTRAINT test_business_completion");
        }
        db.update("UPDATE alert_event_inbox SET next_attempt_at=clock_timestamp() WHERE event_id=?", failed);
        drain();
        assertThat(disposition(failed)).isEqualTo("CREATED");
        assertThat(timeline("ALERT_LINKED")).hasSize(1);
    }

    @Test
    void competingProcessorsAndManualAssociationDoNotDuplicateEffects() throws Exception {
        UUID ownedAlert = UUID.randomUUID();
        UUID manual = UUID.randomUUID();
        db.update("""
                INSERT INTO incidents(id,organization_id,title,severity,status,source,opened_at)
                VALUES (?,?,'Manual','LOW','OPEN','MANUAL',clock_timestamp())
                """, manual, tenant);
        db.update("""
                INSERT INTO incident_alerts(id,organization_id,incident_id,alert_id,service_id,linked_at)
                VALUES (gen_random_uuid(),?,?,?,?,clock_timestamp())
                """, tenant, manual, ownedAlert, service);
        var associated = ingest(tenant, service, ownedAlert, true, "HIGH");
        var start = new CountDownLatch(1);
        ingest(tenant, service, UUID.randomUUID(), true, "HIGH");
        ingest(tenant, service, UUID.randomUUID(), true, "CRITICAL");
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> { start.await(); drain(); return true; });
            var second = pool.submit(() -> { start.await(); drain(); return true; });
            start.countDown();
            assertThat(first.get(15, TimeUnit.SECONDS)).isTrue();
            assertThat(second.get(15, TimeUnit.SECONDS)).isTrue();
        }
        db.update("""
                UPDATE alert_event_inbox SET next_attempt_at=clock_timestamp()
                WHERE organization_id=? AND processing_status='PENDING'
                """, tenant);
        drain();
        assertThat(disposition(associated)).isEqualTo("ALREADY_LINKED");
        assertThat(severity()).containsExactlyInAnyOrder("LOW", "CRITICAL");
        assertThat(timeline("INCIDENT_CREATED")).hasSize(1);
        assertThat(timeline("ALERT_LINKED")).hasSize(2);
        assertThat(db.queryForObject("SELECT incident_id FROM incident_alerts WHERE alert_id=?",
                UUID.class, ownedAlert)).isEqualTo(manual);
    }

    @Test
    void v5PreservesPendingV4Receipts() {
        String schema = "inbox_v5_upgrade";
        Flyway.configure().dataSource(dataSource).schemas(schema).target("4").load().migrate();
        UUID id = UUID.randomUUID();
        db.update("""
                INSERT INTO inbox_v5_upgrade.alert_event_inbox(event_id, organization_id, service_id, alert_id,
                    event_type, schema_version, event_envelope, occurred_at, kafka_topic, kafka_partition, kafka_offset)
                VALUES (?,?,?,?, 'ALERT_OPENED', 1, '{}', now(), 'test.upgrade', 0, 7)
                """, id, tenant, service, UUID.randomUUID());
        Flyway.configure().dataSource(dataSource).schemas(schema).load().migrate();
        assertThat(db.queryForMap("""
                SELECT processing_status, kafka_offset, attempts FROM inbox_v5_upgrade.alert_event_inbox WHERE event_id=?
                """, id)).containsEntry("processing_status", "PENDING").containsEntry("kafka_offset", 7L)
                .containsEntry("attempts", 0);
    }

    private UUID ingest(UUID organization, UUID serviceId, UUID episode, boolean opened, String variant) throws Exception {
        UUID event = UUID.randomUUID();
        var envelope = (ObjectNode) json.readTree(java.nio.file.Files.readString(java.nio.file.Path.of("../../docs/contracts/alert-lifecycle/v1", opened ? "opened.json" : "resolved.json")));
        var payload = (ObjectNode) envelope.get("payload");
        envelope.put("eventId", event.toString()).put("organizationId", organization.toString())
                .put("aggregateId", episode.toString());
        payload.put("alertId", episode.toString()).put("serviceId", serviceId.toString());
        payload.put(opened ? "severity" : "resolutionReason", variant);
        inbox.ingest(decoder.decode(organization + ":" + serviceId, envelope.toString().getBytes(UTF_8)),
                "test.processor", 0, 0);
        return event;
    }

    private String disposition(UUID event) {
        return db.queryForObject("SELECT disposition FROM alert_event_inbox WHERE event_id=?", String.class, event);
    }

    private List<String> severity() {
        return db.queryForList("SELECT severity FROM incidents WHERE organization_id=?", String.class, tenant);
    }

    private List<String> timeline(String type) {
        return db.queryForList("SELECT message FROM incident_timeline WHERE organization_id=? AND event_type=?",
                String.class, tenant, type);
    }

    private void drain() {
        for (int attempt = 0; attempt < 100; attempt++) {
            if (!processor.processOne()) return;
        }
        fail("Inbox did not drain its bounded test workload");
    }
}
