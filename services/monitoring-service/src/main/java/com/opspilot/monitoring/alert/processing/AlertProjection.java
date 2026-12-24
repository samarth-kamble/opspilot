package com.opspilot.monitoring.alert.processing;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.opspilot.monitoring.alert.enums.AlertSource;
import com.opspilot.monitoring.alert.enums.AlertType;
import com.opspilot.monitoring.healthtransition.enums.HealthTransitionEventType;
import com.opspilot.monitoring.outbox.AlertEvent;
import com.opspilot.monitoring.outbox.AlertEventCapture;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AlertProjection {
    private static final Logger LOG = LoggerFactory.getLogger(AlertProjection.class);

    private record Event(UUID id, UUID tenant, UUID service, UUID config, Long revision, Long previousRevision,
                         HealthTransitionEventType type, OffsetDateTime observed, long sequence, int attempts) {}
    private record Episode(UUID id, UUID config, Long revision, Long sequence) {
        boolean matches(Event e) {
            return config != null && config.equals(e.config) && revision.equals(e.revision);
        }
    }
    private record Effect(Event event, String outcome) {}
    private final JdbcTemplate db;
    private final AlertEventCapture capture;
    private final ExternalAlertProjection external;
    private final TransactionTemplate tx;
    private final MeterRegistry metrics;

    public AlertProjection(JdbcTemplate db, PlatformTransactionManager manager, MeterRegistry metrics,
                           ExternalAlertProjection external, AlertEventCapture capture) {
        this.capture = capture;
        this.external = external;
        this.db = db;
        this.metrics = metrics;
        tx = new TransactionTemplate(manager);
        tx.setTimeout(5);
    }

    private static final String HEAD = """
            select e.id,e.organization_id,e.service_id,e.health_check_config_id,e.configuration_revision,
                   e.previous_revision,e.event_type,e.observed_at,e.event_sequence,e.attempts
            from health_transition_events e
            """;

    private List<Event> events(String predicate, Object... args) {
        return db.query(HEAD + predicate, (r,i) -> new Event(r.getObject(1, UUID.class), r.getObject(2, UUID.class),
                r.getObject(3, UUID.class), r.getObject(4, UUID.class), r.getObject(5, Long.class),
                r.getObject(6, Long.class), HealthTransitionEventType.valueOf(r.getString(7)),
                r.getObject(8, OffsetDateTime.class), r.getLong(9), r.getInt(10)), args);
    }

    // A failed transaction must finish rolling back before its retry metadata is written.
    public boolean processOne(int initialDelay, int maxDelay) {
        var attempted = new AtomicReference<Event>();
        try {
            Effect effect = tx.execute(status -> {
                var services = db.queryForList("""
                        select s.id from health_transition_events e join services s on s.id=e.service_id
                        where e.processed_at is null and (e.retry_at is null or e.retry_at<=statement_timestamp())
                        and not exists (select 1 from health_transition_events older where older.service_id=s.id
                            and older.processed_at is null and older.event_sequence<e.event_sequence)
                        order by e.event_sequence limit 1 for update of s skip locked
                        """, UUID.class);
                if (services.isEmpty()) return null;
                var head = events("""
                        where e.service_id=? and e.processed_at is null order by e.event_sequence limit 1
                        """, services.getFirst());
                if (head.isEmpty()) return null;
                Event e = head.getFirst();
                if (!eligible(e)) return null;
                attempted.set(e);
                return new Effect(e, apply(e));
            });
            return measured(effect);
        } catch (RuntimeException failure) {
            Event e = attempted.get();
            if (e == null) throw failure;
            metrics.counter("monitoring.alert.failures").increment();
            if (e.attempts == 0 || e.attempts == 10) {
                LOG.warn("Alert event transaction rolled back; retry scheduled (prior attempts={})", e.attempts);
            }
            tx.executeWithoutResult(status -> {
                db.queryForList("select id from services where id=? for update", UUID.class, e.service);
                long delay = Math.min(maxDelay, (long) initialDelay << Math.min(30, e.attempts));
                db.update("""
                        update health_transition_events set attempts=least(attempts::bigint+1,2147483647),
                            last_attempt_at=clock_timestamp(),retry_at=clock_timestamp()+? * interval '1 millisecond',
                            failure_category='PROCESSING_FAILURE'
                        where id=? and attempts=? and processed_at is null and (retry_at is null or retry_at<=clock_timestamp())
                        and id=(select id from health_transition_events where service_id=? and processed_at is null
                            order by event_sequence limit 1)
                        """, delay,e.id,e.attempts,e.service);
            });
            return true;
        }
    }

    private boolean eligible(Event e) {
        return Boolean.TRUE.equals(db.queryForObject("""
                select retry_at is null or retry_at<=clock_timestamp() from health_transition_events where id=?
                """, Boolean.class,e.id));
    }

    private boolean measured(Effect effect) {
        if (effect == null) return false;
        metrics.counter("monitoring.alert.events","type",effect.event.type.name(),"outcome",effect.outcome).increment();
        if (effect.event.attempts > 0) metrics.counter("monitoring.alert.retried").increment();
        return true;
    }

    private List<Episode> firing(Event e, String fingerprint) {
        return db.query("""
                select a.id,a.health_check_config_id,a.configuration_revision,o.event_sequence from alerts a
                left join health_transition_events o on o.id=a.opening_event_id
                where a.organization_id=? and a.service_id=? and a.fingerprint=? and a.status='FIRING' and a.source='HEALTH_CHECK'
                """,(r,i)->new Episode(r.getObject(1,UUID.class),r.getObject(2,UUID.class),
                r.getObject(3,Long.class),r.getObject(4,Long.class)),e.tenant,e.service,fingerprint);
    }

    private String apply(Event e) {
        switch (e.type) {
            case EXTERNAL_FIRING, EXTERNAL_RESOLVED -> {
                String effect = external.apply(e.id);
                mark(e);
                return effect;
            }
            case INTEGRATION_DISABLED, SERVICE_DEACTIVATED -> {
                if (!external.retireBatch(e.id,e.service,e.type == HealthTransitionEventType.SERVICE_DEACTIVATED))
                    return "retirement_batch";
                if (e.type == HealthTransitionEventType.INTEGRATION_DISABLED) {
                    mark(e);
                    return "retired";
                }
            }
            default -> { }
        }
        String fingerprint = AlertFingerprint.of(e.tenant,e.service,AlertSource.HEALTH_CHECK,AlertType.SERVICE_UNAVAILABLE);
        var episodes = firing(e,fingerprint);
        Episode active = episodes.isEmpty() ? null : episodes.getFirst();
        String result = "noop";
        boolean represented = Boolean.TRUE.equals(db.queryForObject(
                "select exists(select 1 from alert_occurrences where source_event_id=?)",Boolean.class,e.id));
        if (!represented && (active == null || active.sequence == null || active.sequence <= e.sequence)) {
            switch (e.type) {
                case SERVICE_DOWN, RECONCILED_DOWN -> {
                    if (active != null && !active.matches(e)) {
                        // A V4 gap: retire at discovery time without inventing the missing administrative action.
                        retireMismatch(e.tenant,e.service,active.id);
                        active = null;
                    }
                    if (active == null) {
                        UUID id = UUID.randomUUID();
                        db.update("""
                                insert into alerts(id,organization_id,service_id,fingerprint,source,alert_type,title,
                                    description,severity,status,occurrence_count,first_seen_at,last_seen_at,
                                    opening_event_id,health_check_config_id,configuration_revision)
                                values (?,?,?,?,'HEALTH_CHECK','SERVICE_UNAVAILABLE','Service unavailable',?,
                                    'HIGH','FIRING',1,?,?,?,?,?)
                                """,id,e.tenant,e.service,fingerprint,e.type == HealthTransitionEventType.RECONCILED_DOWN
                                ? "The service was DOWN when monitoring state was reconciled."
                                : "The service reached its configured consecutive failure threshold.",
                                e.observed,e.observed,e.id,e.config,e.revision);
                        evidence(id,e);
                        capture.capture(id, AlertEvent.Type.ALERT_OPENED);
                        result = "opened";
                    } else {
                        evidence(active.id,e);
                        db.update("""
                                update alerts set occurrence_count=occurrence_count+1,last_seen_at=greatest(last_seen_at,?),
                                    version=version+1,updated_at=clock_timestamp() where id=?
                                """,e.observed,active.id);
                        result = "extended";
                    }
                }
                case SERVICE_RECOVERED -> {
                    if (active != null && active.matches(e)) {
                        resolve(active.id,e,"SERVICE_RECOVERED");
                        result = "resolved";
                    }
                }
                case MONITORING_PAUSED, MONITORING_RECONFIGURED, SERVICE_DEACTIVATED, MONITORING_RESUMED -> {
                    if (active != null && (active.revision == null || (active.config.equals(e.config)
                            && e.previousRevision != null && active.revision <= e.previousRevision))) {
                        String reason = active.revision != null && active.revision.equals(e.previousRevision)
                                && e.type != HealthTransitionEventType.MONITORING_RESUMED ? e.type.name() : "STATE_RECONCILED";
                        resolve(active.id,e,reason);
                        result = "resolved";
                    }
                }
                case STATE_RECONCILED -> throw new IllegalStateException("Missing reconciliation target");
            }
        }
        mark(e);
        return result;
    }

    private void resolve(UUID alert, Event e, String reason) {
        evidence(alert,e);
        db.update("""
                update alerts a set status='RESOLVED',resolution_reason=?,
                    resolved_at=case when source.observed_at < a.first_seen_at and exists (select 1
                        from health_transition_events o where o.id=a.opening_event_id and o.event_type='RECONCILED_DOWN')
                        then source.created_at else source.observed_at end,
                    updated_at=clock_timestamp(),version=version+1
                from health_transition_events source
                where a.id=? and source.id=?
                """,reason,alert,e.id);
        capture.capture(alert, AlertEvent.Type.ALERT_RESOLVED);
    }

    private void evidence(UUID alert, Event e) {
        db.update("""
                insert into alert_occurrences(id,organization_id,service_id,alert_id,source_event_id,event_type,
                    observed_at,http_status_code,error_type)
                select ?,organization_id,service_id,?,id,event_type,observed_at,http_status_code,error_type
                from health_transition_events where id=?
                """,UUID.randomUUID(),alert,e.id);
    }

    private void mark(Event e) {
        db.update("""
                update health_transition_events set processed_at=clock_timestamp(),retry_at=null,failure_category=null
                where id=? and processed_at is null
                """,e.id);
    }

    private Event discovery(UUID tenant, UUID service, UUID config, Long revision, String type) {
        UUID id = UUID.randomUUID();
        db.update("""
                insert into health_transition_events(id,organization_id,service_id,health_check_config_id,
                    configuration_revision,event_type,observed_at) values (?,?,?,?,?,?,clock_timestamp())
                """,id,tenant,service,config,revision,type);
        return events("where e.id=?",id).getFirst();
    }

    private Event retireMismatch(UUID tenant, UUID service, UUID alert) {
        var event = discovery(tenant,service,null,null,"STATE_RECONCILED");
        resolve(alert,event,"STATE_RECONCILED");
        mark(event);
        return event;
    }

    private static final String CANDIDATES = """
            from (select service_id from service_health_states where status='DOWN'
                  union select service_id from alerts where status='FIRING' and source='HEALTH_CHECK') candidates
            join services s on s.id=candidates.service_id left join health_check_configs c on c.service_id=s.id
            left join service_health_states h on h.service_id=s.id
            left join alerts a on a.service_id=s.id and a.status='FIRING' and a.source='HEALTH_CHECK'
            where not exists(select 1 from health_transition_events e where e.service_id=s.id and e.processed_at is null)
            and ((a.id is null and s.is_active and c.is_enabled and h.status='DOWN')
              or (a.id is not null and (not s.is_active or c.is_enabled is not true
                  or a.health_check_config_id is distinct from c.id or a.configuration_revision is distinct from c.revision
                  or a.opening_event_id is null or h.status='HEALTHY')))
            """;
    public boolean reconcileOne() {
        return measured(tx.execute(status -> {
            var services = db.queryForList("select s.id " + CANDIDATES +
                    " order by s.id limit 1 for update of s skip locked",UUID.class);
            if (services.isEmpty()) return null;
            var rows = db.queryForList("select s.organization_id,c.id as config,c.revision,a.id as alert " +
                    CANDIDATES + " and s.id=? order by a.id limit 1",services.getFirst());
            if (rows.isEmpty()) return null;
            var row = rows.getFirst();
            UUID tenant = (UUID) row.get("organization_id");
            UUID service = services.getFirst();
            UUID obsolete = (UUID) row.get("alert");
            if (obsolete != null) return new Effect(retireMismatch(tenant,service,obsolete),"resolved");
            var e = discovery(tenant,service,(UUID) row.get("config"),(Long) row.get("revision"),"RECONCILED_DOWN");
            return new Effect(e,apply(e));
        }));
    }
}
