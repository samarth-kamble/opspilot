package com.opspilot.monitoring.outbox;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import com.opspilot.monitoring.alert.processing.AlertProjection;
import com.opspilot.monitoring.outbox.OutboxProcessing.Claim;
import com.opspilot.monitoring.outbox.OutboxProcessing.Failure;
import com.opspilot.monitoring.service.management.ServiceManagement;
import com.opspilot.monitoring.support.MonitoringPostgresTest;
import io.micrometer.core.instrument.MeterRegistry;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.*;

class OutboxProcessingTests extends MonitoringPostgresTest {
    @Autowired JdbcTemplate db;
    @Autowired OutboxProcessing processing;
    @Autowired OutboxSettings settings;
    @Autowired AlertProjection projection;
    @Autowired ServiceManagement services;
    @Autowired TransactionTemplate tx;
    @Autowired MeterRegistry metrics;

    final UUID owner = UUID.randomUUID();
    final UUID other = UUID.randomUUID();

    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry registry) { useIsolatedSchema(registry, "outbox_processing"); }

    @BeforeEach
    void clear() { db.execute("truncate services cascade"); }

    private record Episode(UUID tenant, UUID service, UUID opening) {}

    private Episode open(UUID tenant) {
        UUID service = UUID.randomUUID();
        db.update("""
                insert into services(id,organization_id,name,slug,environment,service_type,created_by)
                values (?,?,'Probe',?,'TEST','OTHER',?)
                """, service, tenant, service.toString(), UUID.randomUUID());
        db.update("""
                insert into health_check_configs(id,organization_id,service_id,endpoint_url)
                values (?,?,?,'https://probe.test')
                """, UUID.randomUUID(), tenant, service);
        db.update("insert into service_health_states(service_id,organization_id,status) values (?,?,'DOWN')", service, tenant);
        assertThat(projection.reconcileOne()).isTrue();
        return new Episode(tenant, service, db.queryForObject(
                "select event_id from alert_outbox where service_id=?", UUID.class, service));
    }

    private UUID close(Episode episode) {
        services.pause(episode.tenant, episode.service);
        assertThat(projection.processOne(1000, 60000)).isTrue();
        return db.queryForObject("select event_id from alert_outbox where service_id=? and event_type='ALERT_RESOLVED'",
                UUID.class, episode.service);
    }

    private boolean complete(Claim claim) {
        return processing.complete(claim.event().eventId(), claim.owner(), claim.fencingToken());
    }

    private boolean failClaim(Claim claim) {
        return processing.fail(claim.event().eventId(), claim.owner(), claim.fencingToken(), Failure.TIMEOUT);
    }

    private void expire(UUID event) {
        db.update("update alert_outbox set lease_expires_at=clock_timestamp()-interval '1 second' where event_id=?", event);
    }

    @Test
    void upgradePreservesPopulatedV8(@Autowired DataSource database) {
        String schema = "outbox_upgrade";
        Flyway.configure().dataSource(database).schemas(schema).target("8").load().migrate();
        db.execute("""
                insert into outbox_upgrade.services(id,organization_id,name,slug,environment,service_type,created_by)
                values (gen_random_uuid(),gen_random_uuid(),'Probe','probe','TEST','OTHER',gen_random_uuid())
                """);
        db.execute("""
                insert into outbox_upgrade.alerts(id,organization_id,service_id,fingerprint,source,alert_type,title,
                    severity,status,occurrence_count,first_seen_at,last_seen_at)
                select gen_random_uuid(),organization_id,id,repeat('a',64),'HEALTH_CHECK','SERVICE_UNAVAILABLE',
                    'Probe','HIGH','FIRING',1,now(),now() from outbox_upgrade.services
                """);
        db.execute("""
                insert into outbox_upgrade.alert_outbox(event_id, organization_id, service_id, aggregate_id, aggregate_type,
                    event_type, schema_version, occurred_at, attempts, failure_category, payload)
                select gen_random_uuid(), organization_id, service_id, id, 'ALERT', 'ALERT_OPENED', 1, first_seen_at,
                    3, 'TIMEOUT', jsonb_build_object('alertId',id,'serviceId',service_id,'title',title,
                    'severity',severity,'source',source,'firstSeenAt',first_seen_at,'openingType','SERVICE_DOWN')
                from outbox_upgrade.alerts
                """);
        String original = db.queryForObject("select to_jsonb(o)::text from outbox_upgrade.alert_outbox o", String.class);
        Flyway.configure().dataSource(database).schemas(schema).load().migrate();
        assertThat(db.queryForObject("""
                select (to_jsonb(o)-'lease_owner'-'lease_expires_at'-'fencing_token')::text
                from outbox_upgrade.alert_outbox o where lease_owner is null and lease_expires_at is null and fencing_token=0
                """, String.class)).isEqualTo(original);
    }

    @Test
    void rejectsInvalidLimitsAndLeaseMetadata() {
        assertThat(settings).isEqualTo(new OutboxSettings(25, 30, 1000, 60000));
        assertThatIllegalArgumentException().isThrownBy(() -> new OutboxSettings(101, 30, 1, 2));
        assertThatIllegalArgumentException().isThrownBy(() -> new OutboxSettings(1, 0, 1, 2));
        assertThatIllegalArgumentException().isThrownBy(() -> new OutboxSettings(1, 30, 2, 1));
        assertThatIllegalArgumentException().isThrownBy(() -> processing.claim(null));
        assertThatIllegalArgumentException().isThrownBy(() -> processing.claim(new UUID(0, 0)));
        assertThatIllegalArgumentException().isThrownBy(() -> processing.claim(owner, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> processing.claim(owner, 101));
        open(UUID.randomUUID());
        for (String change : List.of("lease_owner=gen_random_uuid()", "lease_expires_at=now()", "fencing_token=-1",
                "lease_owner=gen_random_uuid(),lease_expires_at=now(),attempts=1,fencing_token=1,"
                        + "publication_status='PUBLISHED',published_at=now()")) {
            assertThatThrownBy(() -> db.execute("update alert_outbox set " + change))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void workersClaimDisjointBoundedBatches() throws Exception {
        for (int i=0; i<6; i++) open(UUID.randomUUID());
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { start.await(); return processing.claim(owner, 3); });
            var b = pool.submit(() -> { start.await(); return processing.claim(other, 3); });
            start.countDown();
            var first = a.get(8, TimeUnit.SECONDS);
            var second = b.get(8, TimeUnit.SECONDS);
            assertThat(first).hasSize(3).allMatch(c -> c.owner().equals(owner));
            assertThat(second).hasSize(3).allMatch(c -> c.owner().equals(other));
            assertThat(first).extracting(Claim::event).doesNotContainAnyElementsOf(second.stream().map(Claim::event).toList());
        }
        assertThat(processing.claim(owner)).isEmpty();
        assertThat(db.queryForObject("""
                select count(*) from alert_outbox where publication_status='PENDING' and lease_expires_at>now()
                and attempts=1 and fencing_token=1 and published_at is null
                """, Integer.class)).isEqualTo(6);
    }

    @Test
    void skipsLockedHeadWithoutWaitingOrOvertakingItsOpening() {
        var first = open(UUID.randomUUID());
        close(first);
        var second = open(first.tenant);
        tx.executeWithoutResult(status -> {
            db.queryForObject("select event_id from alert_outbox where event_id=? for update", UUID.class, first.opening);
            assertThat(processing.claim(other)).extracting(c -> c.event().eventId()).containsExactly(second.opening);
        });
        assertThat(processing.claim(owner)).extracting(c -> c.event().eventId()).containsExactly(first.opening);
    }

    @Test
    void expiredAndSupersededClaimsCannotFinishEvenWithReusedWorkerIdentity() {
        var episode = open(UUID.randomUUID());
        var initial = processing.claim(owner).getFirst();
        assertThat(initial.reclaimed()).isFalse();
        assertThat(processing.claim(other)).isEmpty();
        assertThat(processing.complete(episode.opening, other, initial.fencingToken())).isFalse();
        assertThat(processing.fail(episode.opening, other, initial.fencingToken(), Failure.UNKNOWN)).isFalse();
        expire(episode.opening);
        assertThat(complete(initial)).isFalse();
        assertThat(failClaim(initial)).isFalse();
        var replacement = processing.claim(other).getFirst();
        assertThat(replacement.reclaimed()).isTrue();
        assertThat(replacement.fencingToken()).isEqualTo(2);
        assertThat(replacement.event()).isEqualTo(initial.event());
        assertThat(complete(initial)).isFalse();
        assertThat(failClaim(initial)).isFalse();
        expire(episode.opening);
        var latest = processing.claim(owner).getFirst();
        assertThat(latest.fencingToken()).isEqualTo(3);
        assertThat(latest.attempts()).isEqualTo(3);
        assertThat(complete(initial)).isFalse();
        assertThat(failClaim(initial)).isFalse();
        assertThat(complete(latest)).isTrue();
        assertThat(complete(latest)).isFalse();
        assertThat(failClaim(replacement)).isFalse();
        assertThat(processing.claim(other)).isEmpty();
        assertThat(metrics.counter("monitoring.outbox.reclaimed").count()).isGreaterThanOrEqualTo(2);
        assertThat(metrics.counter("monitoring.outbox.stale").count()).isGreaterThanOrEqualTo(8);
    }

    @Test
    void delayedOpeningBlocksOnlyItsOwnResolutionUntilCompletion() {
        var first = open(UUID.randomUUID());
        var resolution = close(first);
        db.update("update alert_outbox set next_attempt_at=now()-interval '1 day' where event_id=?", resolution);
        var opening = processing.claim(owner).getFirst();
        assertThat(opening.event().eventId()).isEqualTo(first.opening);
        assertThat(processing.claim(other)).isEmpty();
        assertThat(failClaim(opening)).isTrue();
        assertThat(db.queryForObject("""
                select failure_category='TIMEOUT' and publication_status='PENDING' and lease_owner is null
                and lease_expires_at is null and next_attempt_at>clock_timestamp()
                from alert_outbox where event_id=?
                """, Boolean.class, first.opening)).isTrue();
        db.update("update alert_outbox set next_attempt_at=now()+interval '1 day' where event_id=?", first.opening);
        var independent = open(UUID.randomUUID());
        assertThat(processing.claim(other)).extracting(c -> c.event().eventId()).containsExactly(independent.opening);
        db.update("update alert_outbox set next_attempt_at=now() where event_id=?", first.opening);
        var retry = processing.claim(other).getFirst();
        assertThat(retry.event()).isEqualTo(opening.event());
        assertThat(retry.fencingToken()).isGreaterThan(opening.fencingToken());
        assertThat(retry.reclaimed()).isFalse();
        assertThat(complete(retry)).isTrue();
        assertThat(db.queryForObject("""
                select publication_status='PUBLISHED' and published_at is not null and failure_category is null
                    and lease_owner is null and lease_expires_at is null from alert_outbox where event_id=?
                """, Boolean.class, first.opening)).isTrue();
        assertThat(processing.claim(owner)).extracting(c -> c.event().eventId()).containsExactly(resolution);
    }

    @Test
    void resolutionWithoutHistoricalOpeningIsEligible() {
        var episode = open(UUID.randomUUID());
        db.update("delete from alert_outbox where event_id=?", episode.opening);
        UUID resolution = close(episode);
        assertThat(processing.claim(owner)).extracting(c -> c.event().eventId()).containsExactly(resolution);
    }

    @Test
    void retryDelaySaturatesWithoutWrappingOrDiscarding() {
        assertThat(settings.retryDelayMs(1)).isEqualTo(1000);
        assertThat(settings.retryDelayMs(2)).isEqualTo(2000);
        assertThat(settings.retryDelayMs(6)).isEqualTo(32000);
        assertThat(settings.retryDelayMs(7)).isEqualTo(60000);
        assertThat(settings.retryDelayMs(Integer.MAX_VALUE)).isEqualTo(60000);
        var episode = open(UUID.randomUUID());
        db.update("update alert_outbox set attempts=2147483647");
        var claim = processing.claim(owner).getFirst();
        assertThat(claim.attempts()).isEqualTo(Integer.MAX_VALUE);
        assertThat(failClaim(claim)).isTrue();
        assertThat(db.queryForObject("""
                select next_attempt_at between now()+interval '50 seconds' and now()+interval '60 seconds'
                from alert_outbox where event_id=?
                """, Boolean.class, episode.opening)).isTrue();
        db.update("update alert_outbox set next_attempt_at=now()");
        assertThat(processing.claim(other).getFirst().event()).isEqualTo(claim.event());
    }

    @Test
    void claimAndCompletionFailuresRollBackWithoutChangingTheEnvelope() {
        open(UUID.randomUUID());
        var second = open(UUID.randomUUID());
        db.execute("alter table alert_outbox add constraint reject_claim check(event_id<>'" + second.opening
                + "' or lease_owner is null)");
        try {
            assertThatThrownBy(() -> processing.claim(owner)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(db.queryForObject("select count(*) from alert_outbox where attempts=0 and fencing_token=0",
                    Integer.class)).isEqualTo(2);
        } finally { db.execute("alter table alert_outbox drop constraint reject_claim"); }
        var claims = processing.claim(owner);
        db.execute("alter table alert_outbox add constraint reject_completion check(published_at is null)");
        try {
            assertThatThrownBy(() -> complete(claims.getFirst())).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(db.queryForObject("select count(*) from alert_outbox where lease_owner=?",Integer.class,owner)).isEqualTo(2);
        } finally { db.execute("alter table alert_outbox drop constraint reject_completion"); }
        assertThatThrownBy(() -> db.update("update alert_outbox set payload='{}'::jsonb")).isInstanceOf(DataAccessException.class);
        assertThat(complete(claims.getFirst())).isTrue();
    }
}
