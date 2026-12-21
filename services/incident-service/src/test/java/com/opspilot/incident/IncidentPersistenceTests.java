package com.opspilot.incident;

import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.opspilot.incident.alert.entity.IncidentAlert;
import com.opspilot.incident.alert.repository.IncidentAlertRepository;
import com.opspilot.incident.incident.entity.Incident;
import com.opspilot.incident.incident.enums.Severity;
import com.opspilot.incident.incident.enums.Source;
import com.opspilot.incident.incident.enums.Status;
import com.opspilot.incident.incident.repository.IncidentRepository;
import com.opspilot.incident.timeline.entity.TimelineEntry;
import com.opspilot.incident.timeline.enums.ActorType;
import com.opspilot.incident.timeline.enums.EventType;
import com.opspilot.incident.timeline.repository.TimelineEntryRepository;

import static java.util.UUID.randomUUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IncidentPersistenceTests extends IncidentPostgresTest {
    @Autowired IncidentRepository incidents;
    @Autowired IncidentAlertRepository alerts;
    @Autowired TimelineEntryRepository timeline;
    @Autowired JdbcTemplate sql;
    @Autowired TransactionTemplate transaction;
    @Autowired EntityManager database;

    private final UUID org = randomUUID();
    private final Instant opened = Instant.parse("2026-01-01T00:00:00Z");

    private UUID create(Instant time) {
        var incident = new Incident(org, "Slow requests", null, Severity.HIGH, Source.MANUAL, randomUUID(), time);
        incidents.insert(incident);
        return incident.getId();
    }

    private IncidentAlert link(UUID tenant, UUID incident, UUID alert) {
        return new IncidentAlert(tenant, incident, alert, randomUUID(), opened, null);
    }

    private TimelineEntry note(UUID tenant, UUID incident, ActorType actor, UUID user) {
        return new TimelineEntry(tenant, incident, EventType.NOTE_ADDED, actor, user, "Observed", opened);
    }

    @Test
    void provisioningPreservesMigratedDataAndApplicationOwnership() {
        UUID id = create(opened);
        provisionDatabase();
        assertThat(sql.queryForObject("""
                select current_database() = 'opspilot_incident' and current_user = pg_get_userbyid(datdba)
                from pg_database where datname = current_database()
                """, Boolean.class)).isTrue();
        assertThat(sql.queryForObject("select success from flyway_schema_history where version = '1'",
                Boolean.class)).isTrue();
        assertThat(database.getEntityManagerFactory().getProperties().get("hibernate.hbm2ddl.auto"))
                .hasToString("validate");
        assertThat(incidents.find(org, id)).isPresent();
    }

    @Test
    void scopesReadsAndBoundsChronologicalPages() {
        UUID first = create(opened);
        UUID latest = create(opened.plusSeconds(1));
        assertThat(incidents.find(randomUUID(), first)).isEmpty();
        assertThat(incidents.list(randomUUID(), 0, 10)).isEmpty();
        assertThat(incidents.list(org, 0, 1)).extracting(Incident::getId).containsExactly(latest);
        assertThat(incidents.list(org, 1, 1)).extracting(Incident::getId).containsExactly(first);
        assertThatThrownBy(() -> incidents.list(org, 0, 101)).hasRootCauseInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> alerts.list(org, first, 0, 0)).hasRootCauseInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> timeline.list(org, first, -1, 1)).hasRootCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validatesEnumsTextAndOrderedOptionalMilestones() {
        UUID id = create(opened);
        for (String change : new String[] {"severity='URGENT'", "status='DONE'", "source='BOT'",
                "status='INVESTIGATING'", "status='MITIGATED'",
                "title=chr(9)", "description=repeat('x',4001)", "status='RESOLVED'",
                "resolved_at=now()", "status='INVESTIGATING', investigating_at=opened_at-interval '1 day'",
                "status='MITIGATED', investigating_at=now(), mitigated_at=opened_at",
                "status='RESOLVED', mitigated_at=now(), resolved_at=opened_at"}) {
            assertThatThrownBy(() -> sql.update("update incidents set " + change + " where id=?", id))
                    .as(change).isInstanceOf(DataIntegrityViolationException.class);
        }
        sql.update("update incidents set status='RESOLVED', resolved_at=now() where id=?", id);
        assertThat(incidents.find(org, id).orElseThrow().getStatus()).isEqualTo(Status.RESOLVED);
    }

    @Test
    void rejectsStaleVersionAfterIndependentCommit() {
        UUID id = create(opened);
        var stale = incidents.find(org, id).orElseThrow();
        transaction.executeWithoutResult(tx ->
                database.lock(incidents.find(org, id).orElseThrow(), LockModeType.OPTIMISTIC_FORCE_INCREMENT));
        assertThat(incidents.find(org, id).orElseThrow().getVersion()).isEqualTo(stale.getVersion() + 1);
        assertThatThrownBy(() -> transaction.executeWithoutResult(tx -> database.merge(stale)))
                .isInstanceOf(jakarta.persistence.OptimisticLockException.class);
    }

    @Test
    void locksOnlyTheOwningTenantRowUntilCommit() {
        UUID id = create(opened);
        transaction.executeWithoutResult(tx -> {
            assertThat(incidents.lock(randomUUID(), id)).isEmpty();
            assertThat(incidents.lock(org, id)).isPresent();
            try (var workers = Executors.newSingleThreadExecutor()) {
                var attempt = workers.submit(() -> transaction.execute(inner -> {
                    sql.execute("set local lock_timeout = '300ms'");
                    return incidents.lock(org, id);
                }));
                assertThatThrownBy(() -> attempt.get(5, TimeUnit.SECONDS))
                        .rootCause().isInstanceOfSatisfying(SQLException.class,
                                failure -> assertThat(failure.getSQLState()).isEqualTo("55P03"));
            }
        });
        UUID locked = transaction.execute(tx -> incidents.lock(org, id).orElseThrow().getId());
        assertThat(locked).isEqualTo(id);
    }

    @Test
    void linksMultipleEpisodesOncePerOrganization() {
        UUID id = create(opened);
        UUID episode = randomUUID();
        alerts.insert(link(org, id, episode));
        alerts.insert(link(org, id, randomUUID()));
        assertThat(alerts.list(org, id, 0, 10)).hasSize(2);
        assertThat(alerts.findByAlert(org, episode).orElseThrow().getIncidentId()).isEqualTo(id);
        assertThat(alerts.findByAlert(randomUUID(), episode)).isEmpty();
        assertThatThrownBy(() -> alerts.insert(link(org, id, episode)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> alerts.insert(link(randomUUID(), id, randomUUID())))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void concurrentLinksToDifferentIncidentsHaveOneWinner() throws Exception {
        UUID episode = randomUUID();
        UUID first = create(opened);
        UUID second = create(opened);
        var barrier = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(() -> compete(first, episode, barrier));
            var b = workers.submit(() -> compete(second, episode, barrier));
            assertThat(java.util.List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(alerts.findByAlert(org, episode).orElseThrow().getIncidentId()).isIn(first, second);
    }

    private boolean compete(UUID id, UUID episode, CyclicBarrier barrier) {
        try {
            transaction.executeWithoutResult(tx -> {
                alerts.insert(link(org, id, episode));
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
                database.flush();
            });
            return true;
        } catch (RuntimeException failure) {
            assertThat(failure).rootCause().isInstanceOfSatisfying(SQLException.class,
                    cause -> assertThat(cause.getSQLState()).isEqualTo("23505"));
            return false;
        }
    }

    @Test
    void timelineRequiresConsistentTenantAndActor() {
        UUID id = create(opened);
        timeline.append(note(org, id, ActorType.SYSTEM, null));
        timeline.append(note(org, id, ActorType.USER, randomUUID()));
        assertThat(timeline.list(org, id, 0, 10)).hasSize(2);
        assertThat(timeline.list(randomUUID(), id, 0, 10)).isEmpty();
        for (var invalid : new TimelineEntry[] {note(randomUUID(), id, ActorType.SYSTEM, null),
                note(org, id, ActorType.USER, null), note(org, id, ActorType.SYSTEM, randomUUID())}) {
            assertThatThrownBy(() -> timeline.append(invalid)).isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void failedTimelineAppendRollsBackFlushedIncidentAndLink() {
        UUID episode = randomUUID();
        assertThatThrownBy(() -> transaction.executeWithoutResult(tx -> {
            UUID id = create(opened);
            alerts.insert(link(org, id, episode));
            database.flush();
            timeline.append(note(org, id, ActorType.USER, null));
        })).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(incidents.list(org, 0, 10)).isEmpty();
        assertThat(alerts.findByAlert(org, episode)).isEmpty();
    }
}
