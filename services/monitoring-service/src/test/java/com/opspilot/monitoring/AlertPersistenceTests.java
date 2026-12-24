package com.opspilot.monitoring;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import com.opspilot.monitoring.alert.entity.Alert;
import com.opspilot.monitoring.alert.repository.AlertOccurrenceRepository;
import com.opspilot.monitoring.alert.repository.AlertRepository;
import com.opspilot.monitoring.healthcheck.scheduling.HealthCheckLeases;
import com.opspilot.monitoring.healthtransition.repository.HealthTransitionEventRepository;
import com.opspilot.monitoring.support.MonitoringPostgresTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.*;

class AlertPersistenceTests extends MonitoringPostgresTest {
    private static final String FINGERPRINT = "a".repeat(64);
    private static final PageRequest PAGE = PageRequest.of(0, 1);
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource database;
    @Autowired AlertRepository alerts;
    @Autowired AlertOccurrenceRepository occurrences;
    @Autowired HealthTransitionEventRepository transitions;
    @Autowired HealthCheckLeases leases;
    @Autowired TransactionTemplate tx;
    @Autowired EntityManager entities;

    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry registry) {
        useIsolatedSchema(registry, "alert_persistence");
    }

    private UUID service(UUID tenant) {
        var id = UUID.randomUUID();
        jdbc.update("""
                insert into services(id,organization_id,name,slug,environment,service_type,created_by)
                values (?,?,'Service',?,'TEST','OTHER',?)
                """, id, tenant, id.toString(), UUID.randomUUID());
        return id;
    }

    private UUID firing(UUID tenant, UUID service) {
        var id = UUID.randomUUID();
        jdbc.update("""
                insert into alerts(id,organization_id,service_id,fingerprint,source,alert_type,title,severity,status,
                    occurrence_count,first_seen_at,last_seen_at)
                values (?,?,?,?,'HEALTH_CHECK','SERVICE_UNAVAILABLE','Service down','HIGH','FIRING',1,now(),now())
                """, id, tenant, service, FINGERPRINT);
        return id;
    }

    @Test
    void uniquenessSerializesConcurrentEpisodesAndAllowsLaterEpisodes() throws Exception {
        var tenant = UUID.randomUUID();
        var service = service(tenant);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Boolean> attempt = () -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                try {
                    firing(tenant, service);
                    return true;
                } catch (DuplicateKeyException conflict) {
                    return false;
                }
            };
            var a = pool.submit(attempt);
            var b = pool.submit(attempt);
            start.countDown();
            assertThat(a.get(8, TimeUnit.SECONDS)).isNotEqualTo(b.get(8, TimeUnit.SECONDS));
        }
        for (int i = 0; i < 2; i++) {
            var active = alerts.findFiring(tenant, FINGERPRINT).orElseThrow();
            jdbc.update("update alerts set status='RESOLVED',resolved_at=now(),resolution_reason='SERVICE_RECOVERED' where id=?", active.getId());
            firing(tenant, service);
        }
        assertThat(alerts.findByOrganizationIdAndServiceIdOrderByFirstSeenAtDescIdDesc(tenant, service, PAGE).hasNext()).isTrue();
        var other = UUID.randomUUID();
        firing(other, service(other));
        assertThat(alerts.findFiring(other, FINGERPRINT).orElseThrow().getOrganizationId()).isEqualTo(other);
        assertThat(alerts.findByOrganizationIdAndServiceIdOrderByFirstSeenAtDescIdDesc(other, service, PAGE)).isEmpty();
    }

    @Test
    void rejectsInvalidLifecycleMetadataAndStaleAlertVersion() {
        var tenant = UUID.randomUUID();
        var id = firing(tenant, service(tenant));
        for (String invalid : new String[]{"severity='DEBUG'", "status='ACKNOWLEDGED'", "status='RESOLVED'",
                "resolved_at=now()", "resolution_reason='SERVICE_RECOVERED'", "occurrence_count=0",
                "last_seen_at=first_seen_at-interval '1 second'", "fingerprint='invalid'",
                "status='RESOLVED',resolved_at=first_seen_at-interval '1 second',resolution_reason='SERVICE_RECOVERED'"}) {
            assertThatThrownBy(() -> jdbc.update("update alerts set " + invalid + " where id=?", id))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        var detached = alerts.findFiring(tenant, FINGERPRINT).orElseThrow();
        tx.executeWithoutResult(s -> entities.lock(entities.find(Alert.class, id), LockModeType.OPTIMISTIC_FORCE_INCREMENT));
        assertThat(alerts.findFiring(tenant, FINGERPRINT).orElseThrow().getVersion()).isEqualTo(detached.getVersion()+1);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> entities.merge(detached)))
                .isInstanceOf(jakarta.persistence.OptimisticLockException.class);
    }

    @Test
    void evidenceRequiresMatchingTenantServiceAndEventAndSurvivesPruning() {
        var tenant = UUID.randomUUID();
        var service = service(tenant);
        var config = UUID.randomUUID();
        var execution = UUID.randomUUID();
        var event = UUID.randomUUID();
        jdbc.update("insert into health_check_configs(id,organization_id,service_id,endpoint_url) values (?,?,?,'https://probe.test')",
                config,tenant,service);
        jdbc.update("""
                insert into health_transition_events(id,organization_id,service_id,health_check_config_id,execution_id,
                    configuration_revision,event_type,previous_status,current_status,observed_at,error_type)
                values (?,?,?,?,?,1,'SERVICE_DOWN','UNKNOWN','DOWN',now(),'TIMEOUT')
                """, event,tenant,service,config,execution);
        var otherService = service(tenant);
        var wrongAlert = firing(tenant, otherService);
        var otherTenant = UUID.randomUUID();
        var foreignAlert = firing(otherTenant, service(otherTenant));
        assertThatThrownBy(() -> evidence(tenant, otherService, wrongAlert, event)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> evidence(tenant, service, foreignAlert, event)).isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("update alerts set status='RESOLVED',resolved_at=now(),resolution_reason='MONITORING_PAUSED' where id=?",wrongAlert);
        var alert = firing(tenant,service);
        evidence(tenant,service,alert,event);
        assertThatThrownBy(() -> evidence(tenant,service,alert,event)).isInstanceOf(DuplicateKeyException.class);
        jdbc.update("""
                insert into health_check_results(id,organization_id,service_id,health_check_config_id,is_success,
                    execution_id,configuration_revision,outcome_kind,checked_at)
                values (?,?,?,?,false,?,1,'TARGET_FAILURE',now()-interval '40 days')
                """, UUID.randomUUID(),tenant,service,config,execution);
        assertThat(leases.prune(Duration.ofDays(30), 1)).isOne();
        assertThat(transitions.findByProcessedAtIsNullOrderByEventSequence(PAGE).getContent()).hasSize(1);
        assertThat(transitions.findByExecutionId(execution)).isPresent();
        assertThat(occurrences.findByOrganizationIdAndAlertIdOrderByObservedAtDescIdDesc(tenant,alert,PAGE))
                .singleElement().satisfies(row -> assertThat(row.getHttpStatusCode()).isNull());
        assertThat(occurrences.findByOrganizationIdAndAlertIdOrderByObservedAtDescIdDesc(otherTenant,alert,PAGE)).isEmpty();
    }

    private void evidence(UUID tenant, UUID service, UUID alert, UUID event) {
        jdbc.update("""
                insert into alert_occurrences(id,organization_id,service_id,alert_id,source_event_id,event_type,observed_at,error_type)
                values (?,?,?,?,?,'SERVICE_DOWN',now(),'TIMEOUT')
                """, UUID.randomUUID(),tenant,service,alert,event);
    }

    @Test
    void upgradesPopulatedV3WithoutReconstructingTransitions() {
        var schema = "alert_upgrade";
        Flyway.configure().dataSource(database).schemas(schema).target("3").load().migrate();
        var tenant = UUID.randomUUID();
        var service = UUID.randomUUID();
        var config = UUID.randomUUID();
        jdbc.update("insert into alert_upgrade.services(id,organization_id,name,slug,environment,service_type,created_by) values (?,?,'Existing','existing','TEST','OTHER',?)",
                service,tenant,UUID.randomUUID());
        jdbc.update("insert into alert_upgrade.health_check_configs(id,organization_id,service_id,endpoint_url) values (?,?,?,'https://probe.test')",config,tenant,service);
        jdbc.update("insert into alert_upgrade.service_health_states(service_id,organization_id,status) values (?,?,'DOWN')",service,tenant);
        jdbc.update("insert into alert_upgrade.health_check_results(id,organization_id,service_id,health_check_config_id,is_success,checked_at) values (?,?,?,?,false,now())",
                UUID.randomUUID(),tenant,service,config);
        Flyway.configure().dataSource(database).schemas(schema).target("4").load().migrate();
        UUID execution = UUID.randomUUID();
        jdbc.update("""
                insert into alert_upgrade.health_transition_events(id,organization_id,service_id,health_check_config_id,
                    execution_id,configuration_revision,event_type,previous_status,current_status,observed_at,error_type)
                values (?,?,?,?,?,1,'SERVICE_DOWN','DEGRADED','DOWN',now(),'TIMEOUT')
                """,UUID.randomUUID(),tenant,service,config,execution);
        jdbc.update("""
                insert into alert_upgrade.alerts(id,organization_id,service_id,fingerprint,source,alert_type,title,severity,
                    status,occurrence_count,first_seen_at,last_seen_at)
                values (?,?,?,?,'HEALTH_CHECK','SERVICE_UNAVAILABLE','Existing','HIGH','FIRING',1,now(),now())
                """,UUID.randomUUID(),tenant,service,FINGERPRINT);
        Flyway.configure().dataSource(database).schemas(schema).target("5").load().migrate();
        Flyway.configure().dataSource(database).schemas(schema).target("6").load().migrate();
        jdbc.update("""
                insert into alert_upgrade.alert_occurrences(id,organization_id,service_id,alert_id,source_event_id,event_type,observed_at)
                select ?,a.organization_id,a.service_id,a.id,e.id,e.event_type,e.observed_at
                from alert_upgrade.alerts a join alert_upgrade.health_transition_events e on e.service_id=a.service_id
                """,UUID.randomUUID());
        Flyway.configure().dataSource(database).schemas(schema).target("7").load().migrate();
        String before = jdbc.queryForObject("select to_jsonb(a)::text from alert_upgrade.alerts a", String.class);
        Flyway.configure().dataSource(database).schemas(schema).load().migrate();
        assertThat(jdbc.queryForObject("select to_jsonb(a)::text from alert_upgrade.alerts a", String.class)).isEqualTo(before);
        assertThat(jdbc.queryForObject("select count(*) from alert_upgrade.alert_outbox", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from alert_upgrade.alert_occurrences where integration_id is null",Integer.class)).isOne();
        assertThat(jdbc.queryForObject("select acknowledged_at is null and acknowledged_by is null from alert_upgrade.alerts",Boolean.class)).isTrue();
        assertThatThrownBy(() -> jdbc.update("update alert_upgrade.alerts set acknowledged_at=now()"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update alert_upgrade.alerts set acknowledged_by=?",UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("select status from alert_upgrade.service_health_states where service_id=?",String.class,service)).isEqualTo("DOWN");
        assertThat(jdbc.queryForObject("select count(*) from alert_upgrade.health_check_results where health_check_config_id=?",Integer.class,config)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from alert_upgrade.health_transition_events where execution_id=? and processed_at is null",Integer.class,execution)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from alert_upgrade.alerts where opening_event_id is null and status='FIRING'",Integer.class)).isOne();
    }
}
