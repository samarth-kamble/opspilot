package com.opspilot.monitoring.alert.processing;

import java.util.UUID;
import com.opspilot.monitoring.outbox.AlertEvent;
import com.opspilot.monitoring.outbox.AlertEventCapture;
import com.opspilot.monitoring.outbox.AlertOutboxRepository;
import com.opspilot.monitoring.alert.enums.AlertResolutionReason;
import com.opspilot.monitoring.alert.enums.AlertSource;
import com.opspilot.monitoring.healthtransition.enums.HealthTransitionEventType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import com.opspilot.monitoring.service.management.ServiceManagement;
import com.opspilot.monitoring.service.api.ServiceContracts.ConfigurationInput;
import com.opspilot.monitoring.support.MonitoringPostgresTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.*;

class AlertProjectionTests extends MonitoringPostgresTest {
    @Autowired JdbcTemplate db;
    @Autowired AlertOutboxRepository outbox;
    @Autowired AlertProjection projection;
    @Autowired ServiceManagement management;
    @Autowired TransactionTemplate tx;
    record Probe(UUID tenant,UUID service,UUID config) {}

    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry registry) { useIsolatedSchema(registry,"alert_projection"); }

    @BeforeEach
    void clean() { db.execute("truncate services cascade"); }

    Probe probe() {
        var p = new Probe(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID());
        db.update("insert into services(id,organization_id,name,slug,environment,service_type,created_by) values (?,?,'Probe','probe','TEST','OTHER',?)",
                p.service,p.tenant,UUID.randomUUID());
        db.update("insert into health_check_configs(id,organization_id,service_id,endpoint_url) values (?,?,?,'https://probe.test')",
                p.config,p.tenant,p.service);
        db.update("insert into service_health_states(service_id,organization_id,status) values (?,?,'DOWN')",p.service,p.tenant);
        return p;
    }

    UUID observation(Probe p, boolean outage) {
        UUID id = UUID.randomUUID();
        db.update("""
                insert into health_transition_events(id,organization_id,service_id,health_check_config_id,
                    execution_id,configuration_revision,event_type,previous_status,current_status,
                    observed_at,http_status_code,error_type)
                select ?,organization_id,service_id,id,?,revision,?,?,?,clock_timestamp(),?,?
                from health_check_configs where id=?
                """,id,UUID.randomUUID(),outage?"SERVICE_DOWN":"SERVICE_RECOVERED",outage?"HEALTHY":"DOWN",
                outage?"DOWN":"HEALTHY",outage?503:200,outage?"HTTP_ERROR":null,p.config);
        return id;
    }
    boolean step() { return projection.processOne(1000,60000); }
    int count(String table) { return db.queryForObject("select count(*) from "+table,Integer.class); }

    @Test
    void acknowledgementSerializesWithRecoveryAndBelongsOnlyToThatEpisode(
            @Autowired com.opspilot.monitoring.alert.management.AlertManagement alerts) throws Exception {
        var probe = probe();
        observation(probe,true);
        assertThat(step()).isTrue();
        UUID id = db.queryForObject("select id from alerts",UUID.class);
        var actor = new com.opspilot.monitoring.security.MonitoringPrincipal(probe.tenant,UUID.randomUUID());
        observation(probe,false);
        try (var worker = Executors.newSingleThreadExecutor()) {
            tx.executeWithoutResult(transaction -> {
                alerts.acknowledge(actor,id,true);
                try {
                    assertThat(worker.submit(this::step).get(5,TimeUnit.SECONDS)).isFalse();
                } catch (Exception failure) { throw new AssertionError(failure); }
            });
        }
        assertThat(step()).isTrue();
        assertThat(alerts.detail(probe.tenant,id).alert().acknowledgedBy()).isEqualTo(actor.userId());
        observation(probe,true);
        assertThat(step()).isTrue();
        assertThat(db.queryForObject("select acknowledged_at is null and acknowledged_by is null from alerts where status='FIRING'",
                Boolean.class)).isTrue();
    }

    @Test
    void replaysOutageRecoveryAndNewEpisodeInOrder() {
        var p=probe();
        observation(p,false);
        UUID first=observation(p,true);
        observation(p,false);
        UUID second=observation(p,true);
        assertThat(projection.reconcileOne()).isFalse();
        for(int i=0;i<4;i++) assertThat(step()).isTrue();
        assertThat(step()).isFalse();
        assertThat(db.queryForList("select opening_event_id from alerts order by first_seen_at",UUID.class)).containsExactly(first,second);
        assertThat(db.queryForList("select status from alerts order by first_seen_at",String.class)).containsExactly("RESOLVED","FIRING");
        assertThat(db.queryForList("select distinct occurrence_count from alerts",Long.class)).containsExactly(1L);
        assertThat(count("alert_occurrences")).isEqualTo(3);
        assertThat(db.queryForList("select distinct fingerprint from alerts",String.class)).hasSize(1);
        db.update("update health_transition_events set processed_at=null where id=?",first);
        assertThat(step()).isTrue();
        assertThat(count("alert_occurrences")).isEqualTo(3);
    }

    @Test
    void managementChangesRetireOnlyTheirEpisode() {
        var p=probe();
        observation(p,true);
        management.pause(p.tenant,p.service);
        management.pause(p.tenant,p.service);
        management.resume(p.tenant,p.service);
        observation(p,true);
        var update=new ConfigurationInput("https://other.test",null,null,null,null,null,null,null);
        management.configure(p.tenant,p.service,update);
        management.configure(p.tenant,p.service,update);
        observation(p,true);
        management.deactivate(p.tenant,p.service);
        for(int i=0;i<7;i++) assertThat(step()).isTrue();
        assertThat(step()).isFalse();
        assertThat(db.queryForList("select resolution_reason from alerts order by first_seen_at",String.class))
                .containsExactly("MONITORING_PAUSED","MONITORING_RECONFIGURED","SERVICE_DEACTIVATED");
        assertThat(count("alert_occurrences")).isEqualTo(6);
        assertThat(db.queryForList("select payload->>'resolutionReason' from alert_outbox where event_type='ALERT_RESOLVED'",String.class))
                .containsExactlyInAnyOrder("MONITORING_PAUSED","MONITORING_RECONFIGURED","SERVICE_DEACTIVATED");
        var unconfigured=probe();
        db.update("delete from health_check_configs where id=?",unconfigured.config);
        management.deactivate(unconfigured.tenant,unconfigured.service);
        assertThat(step()).isTrue();
        assertThat(count("alerts")).isEqualTo(3);
    }

    @Test
    void retryAfterRollbackBlocksOnlyFailedStream() {
        var p=probe();
        UUID first=observation(p,true);
        UUID recovery=observation(p,false);
        var other=probe();
        observation(other,true);
        db.execute("alter table health_transition_events add constraint fail_marker check (id<>'"+first+"' or processed_at is null)");
        try {
            assertThat(step()).isTrue();
            assertThat(count("alerts")).isZero();
            assertThat(count("alert_outbox")).isZero();
            assertThat(count("alert_occurrences")).isZero();
            assertThat(step()).isTrue();
            assertThat(step()).isFalse();
            assertThat(db.queryForObject("select attempts from health_transition_events where id=?",Integer.class,first)).isOne();
        } finally {
            db.execute("alter table health_transition_events drop constraint fail_marker");
        }
        db.update("update health_transition_events set retry_at=now() where id=?",first);
        assertThat(step()).isTrue();
        db.execute("alter table health_transition_events add constraint fail_resolution check (id<>'"+recovery+"' or processed_at is null)");
        try {
            assertThat(step()).isTrue();
            assertThat(db.queryForObject("select status from alerts where service_id=?",String.class,p.service)).isEqualTo("FIRING");
            assertThat(count("alert_occurrences")).isEqualTo(2);
            assertThat(count("alert_outbox")).isEqualTo(2);
        } finally { db.execute("alter table health_transition_events drop constraint fail_resolution"); }
        db.update("update health_transition_events set retry_at=now() where id=?",recovery);
        assertThat(step()).isTrue();
        assertThat(count("alert_occurrences")).isEqualTo(3);
        assertThat(count("alert_outbox")).isEqualTo(3);
    }

    @Test
    void lateCommitAndServiceLockDoNotSkipOlderSequence() throws Exception {
        var first=probe();
        var second=probe();
        var inserted=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        try(var pool=Executors.newSingleThreadExecutor()) {
            var writer=pool.submit(()->tx.executeWithoutResult(status->{
                db.queryForList("select id from services where id=? for update",first.service);
                observation(first,true);
                inserted.countDown();
                try { assertThat(release.await(8,TimeUnit.SECONDS)).isTrue(); }
                catch(InterruptedException interrupted){throw new AssertionError(interrupted);}
            }));
            try {
                assertThat(inserted.await(8,TimeUnit.SECONDS)).isTrue();
                observation(second,true);
                assertThat(step()).isTrue();
                assertThat(db.queryForList("select service_id from alerts",UUID.class)).containsExactly(second.service);
            } finally {release.countDown();}
            writer.get(8,TimeUnit.SECONDS);
        }
        assertThat(step()).isTrue();
        assertThat(count("alerts")).isEqualTo(2);
    }

    @Test
    void lifecycleWriteFailureRollsBackManagementChange() {
        var p = probe();
        db.execute("alter table health_transition_events add constraint reject_pause check(event_type<>'MONITORING_PAUSED')");
        try {
            assertThatThrownBy(() -> management.pause(p.tenant,p.service))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(db.queryForObject("select revision=1 and is_enabled from health_check_configs where id=?",Boolean.class,p.config)).isTrue();
            assertThat(count("health_transition_events")).isZero();
        } finally { db.execute("alter table health_transition_events drop constraint reject_pause"); }
    }

    @Test
    void kindConstraintsSeparateAdministrativeAndHttpIdentity() {
        var p = probe();
        var event = observation(p,true);
        assertThatThrownBy(() -> db.update("update health_transition_events set execution_id=null where id=?",event))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("update health_transition_events set event_type='MONITORING_RESUMED' where id=?",event))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        management.pause(p.tenant,p.service);
        assertThatThrownBy(() -> db.update("update health_transition_events set previous_revision=null where event_type='MONITORING_PAUSED'"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void simultaneousBootstrapOnlyProjectsEligibleDownService() throws Exception {
        var down = probe();
        var paused = probe();
        var healthy = probe();
        var inactive = probe();
        var missingConfig = probe();
        db.update("update health_check_configs set is_enabled=false where id=?",paused.config);
        db.update("update service_health_states set status='HEALTHY' where service_id=?",healthy.service);
        db.update("update services set is_active=false where id=?",inactive.service);
        db.update("delete from health_check_configs where id=?",missingConfig.config);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var attempt = pool.submit(projection::reconcileOne);
            projection.reconcileOne();
            attempt.get(8,TimeUnit.SECONDS);
        }
        assertThat(projection.reconcileOne()).isFalse();
        assertThat(db.queryForList("select service_id from alerts",UUID.class)).containsExactly(down.service);
        assertThat(count("alert_occurrences")).isOne();
        assertThat(count("alert_outbox")).isOne();
    }

    @Test
    void lockedServiceHeadCannotBeOvertakenByAnotherWorker() throws Exception {
        var p = probe();
        observation(p,true);
        observation(p,false);
        var other = probe();
        observation(other,true);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var transaction = pool.submit(() -> tx.executeWithoutResult(status -> {
                db.queryForList("select id from services where id=? for update",p.service);
                locked.countDown();
                try { assertThat(release.await(8,TimeUnit.SECONDS)).isTrue(); }
                catch (InterruptedException interrupted) { throw new AssertionError(interrupted); }
            }));
            try {
                assertThat(locked.await(8,TimeUnit.SECONDS)).isTrue();
                assertThat(step()).isTrue();
                assertThat(step()).isFalse();
                assertThat(db.queryForList("select service_id from alerts",UUID.class)).containsExactly(other.service);
            } finally { release.countDown(); }
            transaction.get(8,TimeUnit.SECONDS);
            var both = pool.submit(this::step);
            step();
            both.get(8,TimeUnit.SECONDS);
            step();
            assertThat(db.queryForList("select status from alerts where service_id=?",String.class,p.service))
                    .containsExactly("RESOLVED");
            assertThat(count("alert_occurrences")).isEqualTo(3);
        }
    }

    @Test
    void retryDelayCapsWithoutCounterOverflow() {
        var p = probe();
        UUID event = observation(p,true);
        db.execute("alter table alert_occurrences add constraint fail_evidence check(false)");
        try {
            for (int attempt=0; attempt<3; attempt++) {
                assertThat(projection.processOne(1000,2000)).isTrue();
                double ms = db.queryForObject("select extract(epoch from retry_at-last_attempt_at)*1000 from health_transition_events where id=?",
                        Double.class,event);
                assertThat(ms).isBetween(attempt == 0 ? 999d : 1999d,attempt == 0 ? 1050d : 2050d);
                db.update("update health_transition_events set retry_at=now() where id=?",event);
            }
            db.update("update health_transition_events set attempts=2147483647 where id=?",event);
            assertThat(step()).isTrue();
            assertThat(db.queryForObject("select attempts from health_transition_events where id=?",Integer.class,event))
                    .isEqualTo(Integer.MAX_VALUE);
        } finally { db.execute("alter table alert_occurrences drop constraint fail_evidence"); }
    }

    @Test
    void inFlightRecoveryKeepsOriginalEvidenceTimeAfterBootstrap() {
        var p=probe();
        assertThat(projection.reconcileOne()).isTrue();
        UUID event=observation(p,false);
        db.update("update health_transition_events set observed_at=observed_at-interval '1 minute' where id=?",event);
        assertThat(step()).isTrue();
        assertThat(db.queryForObject("""
                select a.resolved_at=e.created_at and o.observed_at=e.observed_at and o.observed_at<a.first_seen_at
                from alerts a join alert_occurrences o on o.alert_id=a.id
                join health_transition_events e on e.id=o.source_event_id where e.id=?
                """,Boolean.class,event)).isTrue();
    }

    @Test
    void reconciliationDetectsAndRetiresWithoutInventingObservation() {
        var p=probe();
        assertThat(projection.reconcileOne()).isTrue();
        assertThat(projection.reconcileOne()).isFalse();
        db.update("update service_health_states set status='UNKNOWN' where service_id=?",p.service);
        assertThat(projection.reconcileOne()).isFalse();
        db.update("update health_check_configs set revision=revision+1 where id=?",p.config);
        assertThat(projection.reconcileOne()).isTrue();
        assertThat(db.queryForList("select resolution_reason from alerts",String.class)).containsExactly("STATE_RECONCILED");
        assertThat(db.queryForList("select event_type from alert_occurrences order by observed_at",String.class))
                .containsExactly("RECONCILED_DOWN","STATE_RECONCILED");
        assertThat(db.queryForObject("select payload->>'openingType' from alert_outbox where event_type='ALERT_OPENED'",
                String.class)).isEqualTo("RECONCILED_DOWN");
        assertThat(db.queryForObject("select payload->>'resolutionReason' from alert_outbox where event_type='ALERT_RESOLVED'",
                String.class)).isEqualTo("STATE_RECONCILED");
        assertThat(db.queryForObject("select count(execution_id) from health_transition_events",Integer.class)).isZero();
        assertThat(projection.reconcileOne()).isFalse();
    }

    @Test
    void capturesEpisodeIdentityAndEffectiveTimesAcrossRecoveryAndRecurrence(
            @Autowired com.opspilot.monitoring.alert.management.AlertManagement alerts,
            @Autowired tools.jackson.databind.ObjectMapper json) {
        var p = probe();
        observation(p, true);
        assertThat(step()).isTrue();
        var opening = outbox.pending(10).getFirst().event();
        assertThat(opening.schemaVersion()).isOne();
        assertThat(opening.aggregateType()).isEqualTo(AlertEvent.Aggregate.ALERT);
        assertThat(opening.eventType()).isEqualTo(AlertEvent.Type.ALERT_OPENED);
        assertThat(opening.organizationId()).isEqualTo(p.tenant);
        assertThat(opening.aggregateId()).isEqualTo(db.queryForObject("select id from alerts", UUID.class));
        var payload = (AlertEvent.OpenedV1) opening.payload();
        assertThat(payload.alertId()).isEqualTo(opening.aggregateId());
        assertThat(payload.serviceId()).isEqualTo(p.service);
        assertThat(payload.source()).isEqualTo(AlertSource.HEALTH_CHECK);
        assertThat(payload.openingType()).isEqualTo(HealthTransitionEventType.SERVICE_DOWN);
        assertThat(payload.firstSeenAt()).isEqualTo(opening.occurredAt());
        assertThat(json.readTree(json.writeValueAsString(opening)).propertyNames()).containsExactlyInAnyOrder(
                "eventId","eventType","schemaVersion","organizationId","aggregateType","aggregateId","occurredAt","payload");

        var principal = new com.opspilot.monitoring.security.MonitoringPrincipal(p.tenant, UUID.randomUUID());
        alerts.acknowledge(principal, opening.aggregateId(), true);
        alerts.acknowledge(principal, opening.aggregateId(), false);
        observation(p, true);
        assertThat(step()).isTrue();
        assertThat(count("alert_outbox")).isOne();
        assertThat(db.queryForObject("select occurrence_count from alerts", Long.class)).isEqualTo(2L);
        for (boolean outage : new boolean[]{false, false, true}) {
            observation(p, outage);
            assertThat(step()).isTrue();
        }
        var events = outbox.pending(10).stream().map(AlertOutboxRepository.Pending::event).toList();
        assertThat(events).hasSize(3);
        assertThat(events.getFirst()).isEqualTo(opening);
        var resolution = events.get(1);
        assertThat(resolution.aggregateId()).isEqualTo(opening.aggregateId());
        assertThat(resolution.eventType()).isEqualTo(AlertEvent.Type.ALERT_RESOLVED);
        var closed = (AlertEvent.ResolvedV1) resolution.payload();
        assertThat(closed.resolutionReason()).isEqualTo(AlertResolutionReason.SERVICE_RECOVERED);
        assertThat(closed.resolvedAt()).isEqualTo(resolution.occurredAt());
        assertThat(events.getLast().eventType()).isEqualTo(AlertEvent.Type.ALERT_OPENED);
        assertThat(events.getLast().aggregateId()).isNotEqualTo(opening.aggregateId());
        assertThat(db.queryForObject("select count(distinct fingerprint) from alerts", Integer.class)).isOne();
    }

    @Test
    void failingOutboxRollsBackBothTransitionsAndHeadRetriesExactlyOnce() {
        var p = probe();
        for (boolean outage : new boolean[]{true, false}) {
            UUID event = observation(p, outage);
            db.execute("alter table alert_outbox add constraint reject_append check (false) not valid");
            try {
                assertThat(step()).isTrue();
                assertThat(count("alert_outbox")).isEqualTo(outage ? 0 : 1);
                assertThat(count("alert_occurrences")).isEqualTo(outage ? 0 : 1);
                assertThat(count("alerts where status='FIRING'")).isEqualTo(outage ? 0 : 1);
                assertThat(count("alerts where status='RESOLVED'")).isZero();
                assertThat(db.queryForObject("""
                        select processed_at is null and attempts=1 and retry_at is not null
                        from health_transition_events where id=?
                        """, Boolean.class, event)).isTrue();
            } finally {
                db.execute("alter table alert_outbox drop constraint reject_append");
            }
            db.update("update health_transition_events set retry_at=now() where id=?", event);
            assertThat(step()).isTrue();
            assertThat(step()).isFalse();
            assertThat(count("alert_outbox")).isEqualTo(outage ? 1 : 2);
            assertThat(count("alert_occurrences")).isEqualTo(outage ? 1 : 2);
        }
    }

    @Test
    void concurrentProjectionAndRecaptureKeepOneImmutableOpening(@Autowired AlertEventCapture capture) throws Exception {
        var p = probe();
        observation(p, true);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> { start.await(); return step(); });
            var second = workers.submit(() -> { start.await(); return step(); });
            start.countDown();
            assertThat(java.util.List.of(first.get(8, TimeUnit.SECONDS), second.get(8, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        var original = outbox.pending(100);
        assertThat(original).hasSize(1);
        var event = original.getFirst().event();
        assertThatThrownBy(() -> capture.capture(event.aggregateId(), event.eventType()))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
        tx.executeWithoutResult(status -> capture.capture(event.aggregateId(), event.eventType()));
        assertThat(outbox.pending(100)).isEqualTo(original);
        assertThatThrownBy(() -> db.update("update alert_outbox set payload=payload || '{\"title\":\"changed\"}'::jsonb"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> db.update("""
                insert into alert_outbox(event_id,organization_id,service_id,aggregate_type,aggregate_id,event_type,
                    schema_version,occurred_at,payload)
                select ?,?,service_id,aggregate_type,aggregate_id,event_type,schema_version,occurred_at,payload
                from alert_outbox
                """, UUID.randomUUID(), UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void pendingReadIsBoundedDueOnlyAndStableAcrossTies() {
        for (int i=0; i<4; i++) {
            observation(probe(), true);
            assertThat(step()).isTrue();
        }
        var ids = db.queryForList("select event_id from alert_outbox order by created_at, event_id", UUID.class);
        db.update("update alert_outbox set publication_status='PUBLISHED',published_at=now() where event_id=?", ids.getFirst());
        db.update("update alert_outbox set next_attempt_at=now()+interval '1 hour' where event_id=?", ids.getLast());
        db.update("update alert_outbox set next_attempt_at=statement_timestamp()-interval '1 minute' where event_id in (?,?)",
                ids.get(1), ids.get(2));
        var due = outbox.pending(100);
        assertThat(due).hasSize(2);
        assertThat(outbox.pending(1)).containsExactly(due.getFirst());
        assertThat(due).extracting(row -> row.event().eventId()).containsExactly(ids.get(1), ids.get(2));
        assertThatThrownBy(() -> outbox.pending(0)).isInstanceOf(InvalidDataAccessApiUsageException.class);
        assertThatThrownBy(() -> outbox.pending(101)).isInstanceOf(InvalidDataAccessApiUsageException.class);
        assertThatThrownBy(() -> db.update("update alert_outbox set attempts=-1")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("update alert_outbox set published_at=now() where publication_status='PENDING'"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
