package com.opspilot.monitoring.alert.processing;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.opspilot.monitoring.integration.WebhookDigests;
import com.opspilot.monitoring.outbox.AlertEvent;
import com.opspilot.monitoring.outbox.AlertEventCapture;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class ExternalAlertProjection {
    private static final int RETIRE_BATCH=25;
    private final JdbcTemplate db;
    private final AlertEventCapture capture;

    ExternalAlertProjection(JdbcTemplate db, AlertEventCapture capture) {
        this.db = db;
        this.capture = capture;
    }

    private record Delivery(UUID tenant,UUID service,UUID integration,String key,String severity,String title,
            String description,OffsetDateTime sourceTime,OffsetDateTime effectiveTime,boolean firing) {}

    String apply(UUID event) {
        var data=db.queryForObject("""
                select e.organization_id,e.service_id,e.integration_id,d.condition_key,d.severity,d.title,d.description,
                    d.occurred_at,e.observed_at,d.status from health_transition_events e join webhook_deliveries d
                    on d.integration_id=e.integration_id and d.id=e.delivery_id where e.id=? and not d.stale
                    and e.event_type=concat('EXTERNAL_',d.status)
                """,(r,n)->new Delivery(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),
                r.getString(4),r.getString(5),r.getString(6),r.getString(7),r.getObject(8,OffsetDateTime.class),
                r.getObject(9,OffsetDateTime.class),"FIRING".equals(r.getString(10))),event);
        if (Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from alert_occurrences where source_event_id=?)",
                Boolean.class,event))) return "noop";
        String fingerprint=WebhookDigests.fingerprint(data.tenant,data.service,data.integration,data.key);
        var active=db.queryForList("""
                select id from alerts where organization_id=? and service_id=? and integration_id=? and
                source='EXTERNAL_WEBHOOK' and status='FIRING' and fingerprint=?
                """,UUID.class,data.tenant,data.service,data.integration,fingerprint);
        UUID alert;
        String effect;
        if (active.isEmpty()) {
            if (!data.firing) return "noop";
            alert=UUID.randomUUID();
            db.update("""
                    insert into alerts(id,organization_id,service_id,integration_id,fingerprint,source,alert_type,title,description,
                        severity,status,occurrence_count,first_seen_at,last_seen_at,opening_event_id)
                    values (?,?,?,?,?,'EXTERNAL_WEBHOOK','EXTERNAL_CONDITION',?,?,?,'FIRING',1,?,?,?)
                    """,alert,data.tenant,data.service,data.integration,fingerprint,data.title,data.description,data.severity,
                    data.effectiveTime,data.effectiveTime,event);
            capture.capture(alert, AlertEvent.Type.ALERT_OPENED);
            effect="opened";
        } else {
            alert=active.getFirst();
            if(data.firing) {
                db.update("""
                        update alerts set title=?,description=?,severity=?,occurrence_count=occurrence_count+1,
                            last_seen_at=?,version=version+1,updated_at=clock_timestamp() where id=?
                        """,data.title,data.description,data.severity,data.effectiveTime,alert);
                effect="extended";
            } else {
                resolve(alert,"EXTERNAL_RESOLVED",data.effectiveTime);
                effect="resolved";
            }
        }
        evidence(event,alert,data.sourceTime);
        return effect;
    }

    // The coordinator stays at the stream head until all earlier active episodes are retired.
    boolean retireBatch(UUID coordinator,UUID service,boolean entireService) {
        String scope=entireService ? "" : " and integration_id=(select integration_id from health_transition_events where id=?)";
        String sql="select id from alerts where service_id=? and source='EXTERNAL_WEBHOOK' and status='FIRING'"+scope+" order by id limit ?";
        List<UUID> ids=entireService ? db.queryForList(sql,UUID.class,service,RETIRE_BATCH) :
                db.queryForList(sql,UUID.class,service,coordinator,RETIRE_BATCH);
        for(UUID alert:ids) {
            UUID evidence=UUID.randomUUID();
            var at=db.queryForObject("""
                    insert into health_transition_events(id,organization_id,service_id,integration_id,event_type,observed_at,processed_at)
                    select ?,a.organization_id,a.service_id,a.integration_id,'EXTERNAL_RETIRED',c.observed_at,clock_timestamp()
                    from alerts a join health_transition_events c on c.id=? and c.service_id=a.service_id where a.id=?
                    returning observed_at
                    """,OffsetDateTime.class,evidence,coordinator,alert);
            resolve(alert,entireService?"SERVICE_DEACTIVATED":"INTEGRATION_DISABLED",at);
            evidence(evidence,alert,at);
        }
        return ids.size()<RETIRE_BATCH;
    }

    private void resolve(UUID alert,String reason,OffsetDateTime at) {
        db.update("""
                update alerts set status='RESOLVED',resolution_reason=?,resolved_at=?,updated_at=clock_timestamp(),
                version=version+1 where id=?
                """,reason,at,alert);
        capture.capture(alert, AlertEvent.Type.ALERT_RESOLVED);
    }

    private void evidence(UUID event,UUID alert,OffsetDateTime at) {
        db.update("""
                insert into alert_occurrences(id,organization_id,service_id,integration_id,alert_id,source_event_id,event_type,observed_at)
                select ?,organization_id,service_id,integration_id,?,id,event_type,? from health_transition_events where id=?
                """,UUID.randomUUID(),alert,at,event);
    }
}
