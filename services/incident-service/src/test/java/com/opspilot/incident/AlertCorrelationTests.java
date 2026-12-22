package com.opspilot.incident;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;

import com.opspilot.incident.alert.repository.IncidentAlertRepository;
import com.opspilot.incident.alert.service.AlertCorrelation;
import com.opspilot.incident.alert.service.AlertOpening;
import com.opspilot.incident.alert.service.AlertOpening.Level;
import com.opspilot.incident.incident.enums.Severity;
import com.opspilot.incident.incident.enums.Source;
import com.opspilot.incident.incident.enums.Status;
import com.opspilot.incident.incident.repository.IncidentRepository;
import com.opspilot.incident.timeline.entity.TimelineEntry;
import com.opspilot.incident.timeline.enums.ActorType;
import com.opspilot.incident.timeline.enums.EventType;
import com.opspilot.incident.timeline.repository.TimelineEntryRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static java.util.UUID.randomUUID;
import static org.assertj.core.api.Assertions.*;

class AlertCorrelationTests extends IncidentPostgresTest {
    @Autowired AlertCorrelation correlation;
    @Autowired IncidentRepository incidents;
    @Autowired IncidentAlertRepository alerts;
    @Autowired TimelineEntryRepository timeline;
    @Autowired JdbcTemplate sql;
    @Autowired DataSource dataSource;

    private final UUID org = randomUUID();
    private final UUID service = randomUUID();

    private AlertOpening opening(UUID workspace, UUID source, UUID episode, Level level) {
        return new AlertOpening(randomUUID(), workspace, episode, source, level, "Queue delays",
                AlertOpening.Origin.EXTERNAL_WEBHOOK, Instant.parse("2025-01-01T00:00:00Z"));
    }

    private AlertOpening next(Level level) {
        return opening(org, service, randomUUID(), level);
    }

    @Test
    void usesHistoricalEvidenceWithoutInventingImpactOrCause() {
        var event = next(Level.INFO);
        UUID id = correlation.correlate(event);
        var incident = incidents.find(org, id).orElseThrow();
        assertThat(incident.getSource()).isEqualTo(Source.ALERT_CORRELATION);
        assertThat(incident.getStatus()).isEqualTo(Status.OPEN);
        assertThat(incident.getTitle()).isEqualTo(event.title());
        assertThat(incident.getDescription()).contains(event.occurredAt().toString());
        assertThat(incident.getSeverity()).isEqualTo(Severity.LOW);
        assertThat(incident.getRootCause()).isNull();
        assertThat(incident.getCreatedBy()).isNull();
        assertThat(alerts.findByAlert(org, event.alertId()).orElseThrow().getLinkedBy()).isNull();
        var history = timeline.list(org, id, 0, 10);
        assertThat(history).extracting(TimelineEntry::getEventType)
                .containsExactlyInAnyOrder(EventType.INCIDENT_CREATED, EventType.ALERT_LINKED);
        assertThat(history).allMatch(e -> e.getActorType() == ActorType.SYSTEM && e.getActorId() == null);
    }

    @Test
    void escalatesOnlyForNewEpisodesAndNeverDowngrades() {
        var event = next(Level.MEDIUM);
        var id = correlation.correlate(event);
        assertThat(correlation.correlate(opening(org, service, event.alertId(), Level.CRITICAL))).isEqualTo(id);
        assertThat(incidents.find(org, id).orElseThrow().getSeverity()).isEqualTo(Severity.MEDIUM);
        assertThat(correlation.correlate(next(Level.HIGH))).isEqualTo(id);
        assertThat(correlation.correlate(next(Level.LOW))).isEqualTo(id);
        assertThat(incidents.find(org, id).orElseThrow().getSeverity()).isEqualTo(Severity.HIGH);
        assertThat(alerts.list(org, id, 0, 10)).hasSize(3);
        assertThat(timeline.list(org, id, 0, 10)).filteredOn(e -> e.getEventType() == EventType.SEVERITY_CHANGED)
                .hasSize(1);
    }

    @Test
    void isolatesServicesAndTenantsAtTheSameTime() {
        var event = next(Level.HIGH);
        var first = correlation.correlate(event);
        var second = correlation.correlate(opening(org, randomUUID(), randomUUID(), Level.HIGH));
        var third = correlation.correlate(opening(randomUUID(), service, event.alertId(), Level.HIGH));
        assertThat(List.of(first, second, third)).doesNotHaveDuplicates();
        assertThat(incidents.list(org, 0, 10)).hasSize(2);
        assertThat(incidents.find(org, third)).isEmpty();
    }

    @Test
    void replayAfterResolutionIsInertButNewEpisodeStartsAnotherIncident() {
        var first = next(Level.HIGH);
        var id = correlation.correlate(first);
        sql.update("update incidents set status='RESOLVED',resolved_at=now() where id=?", id);
        assertThat(correlation.correlate(first)).isEqualTo(id);
        assertThat(incidents.find(org, id).orElseThrow().getStatus()).isEqualTo(Status.RESOLVED);
        assertThat(timeline.list(org, id, 0, 10)).hasSize(2);
        assertThat(correlation.correlate(next(Level.LOW))).isNotEqualTo(id);
        assertThat(incidents.list(org, 0, 10)).hasSize(2);
    }

    @Test
    void simultaneousOpeningsAndRedeliveryConverge() throws Exception {
        var repeated = next(Level.HIGH);
        var events = List.of(repeated, repeated, next(Level.INFO), next(Level.CRITICAL), next(Level.MEDIUM));
        var start = new CyclicBarrier(events.size());
        try (var workers = Executors.newFixedThreadPool(events.size())) {
            var futures = events.stream().map(event -> workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return correlation.correlate(event);
            })).toList();
            var id = futures.getFirst().get(15, TimeUnit.SECONDS);
            for (var result : futures) assertThat(result.get(15, TimeUnit.SECONDS)).isEqualTo(id);
            assertThat(incidents.list(org, 0, 10)).hasSize(1);
            assertThat(incidents.find(org, id).orElseThrow().getSeverity()).isEqualTo(Severity.CRITICAL);
            assertThat(alerts.list(org, id, 0, 10)).hasSize(4);
            assertThat(timeline.list(org, id, 0, 20)).filteredOn(e -> e.getEventType() == EventType.ALERT_LINKED)
                    .hasSize(4);
        }
    }

    @Test
    void failedEvidenceRollsBackNewIncidentAndEscalation() {
        var event = next(Level.CRITICAL);
        sql.execute("alter table incident_timeline add constraint reject_episode check (message not like '%"
                + event.alertId() + "%' or event_type <> 'ALERT_LINKED') not valid");
        try {
            assertThatThrownBy(() -> correlation.correlate(event)).isInstanceOf(RuntimeException.class);
            assertThat(incidents.list(org, 0, 10)).isEmpty();
            var id = correlation.correlate(next(Level.LOW));
            assertThatThrownBy(() -> correlation.correlate(event)).isInstanceOf(RuntimeException.class);
            assertThat(incidents.find(org, id).orElseThrow().getSeverity()).isEqualTo(Severity.LOW);
            assertThat(alerts.findByAlert(org, event.alertId())).isEmpty();
            assertThat(timeline.list(org, id, 0, 10)).hasSize(2);
        } finally {
            sql.execute("alter table incident_timeline drop constraint reject_episode");
        }
    }

    @Test
    void upgradesExistingManualIncidentFromV2() {
        String schema = "upgrade_test";
        Flyway.configure().dataSource(dataSource).schemas(schema).target("2").load().migrate();
        UUID id = randomUUID();
        sql.update("""
                insert into upgrade_test.incidents(id,organization_id,title,severity,status,source,opened_at)
                values (?,?,'Existing','LOW','OPEN','MANUAL',now())
                """, id, org);
        Flyway.configure().dataSource(dataSource).schemas(schema).load().migrate();
        assertThat(sql.queryForObject("""
                select title from upgrade_test.incidents where id=? and correlation_service_id is null
                """, String.class, id)).isEqualTo("Existing");
        assertThatThrownBy(() -> sql.update("update upgrade_test.incidents set correlation_service_id=? where id=?",
                service, id)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
}
