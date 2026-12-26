package com.opspilot.incident.messaging;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.opspilot.incident.alert.repository.IncidentAlertRepository;
import com.opspilot.incident.alert.service.AlertCorrelation;
import com.opspilot.incident.alert.service.AlertOpening;
import com.opspilot.incident.incident.repository.IncidentRepository;
import com.opspilot.incident.timeline.entity.TimelineEntry;
import com.opspilot.incident.timeline.enums.ActorType;
import com.opspilot.incident.timeline.enums.EventType;
import com.opspilot.incident.timeline.repository.TimelineEntryRepository;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@EnableConfigurationProperties(InboxProcessingSettings.class)
class InboxBusinessProcessor {
    private static final Logger LOG = LoggerFactory.getLogger(InboxBusinessProcessor.class);
    private static final String METRIC = "incident.inbox.processing.";

    private enum Disposition {
        CREATED, REUSED, ALREADY_LINKED, RESOLUTION_RECORDED, RESOLUTION_UNMATCHED, RESOLUTION_DUPLICATE
    }

    private enum Failure { DATABASE, CONTRACT, PROCESSING }

    private record Work(UUID id, String envelope, UUID organization, UUID service, int attempts) {}
    private record Effect(Disposition disposition, boolean escalated) {}

    private final JdbcTemplate db;
    private final AlertLifecycleDecoder decoder;
    private final AlertCorrelation correlation;
    private final IncidentAlertRepository alerts;
    private final IncidentRepository incidents;
    private final TimelineEntryRepository timeline;
    private final InboxProcessingSettings settings;
    private final MeterRegistry metrics;
    private final TransactionTemplate transaction;

    InboxBusinessProcessor(JdbcTemplate db, AlertLifecycleDecoder decoder, AlertCorrelation correlation,
            IncidentAlertRepository alerts, IncidentRepository incidents, TimelineEntryRepository timeline,
            InboxProcessingSettings settings, MeterRegistry metrics, PlatformTransactionManager manager) {
        this.db = db;
        this.decoder = decoder;
        this.correlation = correlation;
        this.alerts = alerts;
        this.incidents = incidents;
        this.timeline = timeline;
        this.settings = settings;
        this.metrics = metrics;
        this.transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transaction.setTimeout(5);
    }

    boolean processOne() {
        var selected = new AtomicReference<Work>();
        Effect effect;
        try {
            effect = transaction.execute(status -> {
                var work = claim();
                if (work == null) return null;
                selected.set(work);
                // Decode the durable representation. PostgreSQL can add whitespace
                // when rendering JSONB, so this path does not use the wire size limit.
                var event = decoder.decodeStored(work.organization() + ":" + work.service(), work.envelope());
                if (!work.id().equals(event.eventId())) throw new InboxDeliveryFailure(
                        InboxDeliveryFailure.Category.MALFORMED);
                var result = apply(event);
                int completed = db.update("""
                        UPDATE alert_event_inbox SET processing_status='PROCESSED', processed_at=clock_timestamp(),
                            disposition=?, attempts=least(attempts::bigint+1,2147483647), failure_category=NULL
                        WHERE event_id=?
                        """, result.disposition().name(), work.id());
                if (completed != 1) throw new IllegalStateException("Inbox completion did not update its claim");
                return result;
            });
        } catch (RuntimeException failure) {
            var category = failure instanceof InboxDeliveryFailure ? Failure.CONTRACT
                    : failure instanceof DataAccessException ? Failure.DATABASE : Failure.PROCESSING;
            metrics.counter(METRIC + "failures", "category", category.name()).increment();
            var work = selected.get();
            if (work == null) {
                LOG.warn("Incident inbox polling failed ({})", category);
                return false;
            }
            return scheduleRetry(work, category);
        }
        if (effect == null) return false;
        LOG.debug("Inbox business event_id={} outcome={}", selected.get().id(), effect.disposition());
        metrics.counter(METRIC + "processed", "disposition", effect.disposition().name()).increment();
        if (effect.escalated()) metrics.counter(METRIC + "escalations").increment();
        return true;
    }

    private Work claim() {
        return db.query("""
                SELECT e.event_id, e.event_envelope, e.organization_id, e.service_id, e.attempts
                FROM alert_event_inbox e
                WHERE e.processing_status='PENDING' AND e.next_attempt_at <= statement_timestamp()
                  AND (e.event_type='ALERT_OPENED' OR NOT EXISTS (
                      SELECT 1 FROM alert_event_inbox opening
                      WHERE opening.organization_id=e.organization_id AND opening.alert_id=e.alert_id
                        AND opening.event_type='ALERT_OPENED' AND opening.processing_status IN ('PENDING','QUARANTINED')
                  ))
                ORDER BY e.next_attempt_at, e.received_at, e.event_id
                LIMIT 1 FOR UPDATE OF e SKIP LOCKED
                """, (row, index) -> new Work(row.getObject("event_id", UUID.class), row.getString("event_envelope"),
                row.getObject("organization_id", UUID.class), row.getObject("service_id", UUID.class),
                row.getInt("attempts"))).stream().findFirst().orElse(null);
    }

    private Effect apply(AlertLifecycleEvent event) {
        return switch (event.payload()) {
            case AlertLifecycleEvent.OpenedV1 opened -> {
                var opening = new AlertOpening(event.eventId(), event.organizationId(), opened.alertId(),
                        opened.serviceId(), opened.severity(), opened.title(), opened.source(), event.occurredAt());
                var result = correlation.correlateInTransaction(opening, opened.openingType().name());
                yield new Effect(Disposition.valueOf(result.effect().name()), result.escalated());
            }
            case AlertLifecycleEvent.ResolvedV1 resolved -> new Effect(recordResolution(event, resolved), false);
        };
    }

    private Disposition recordResolution(AlertLifecycleEvent event, AlertLifecycleEvent.ResolvedV1 resolved) {
        var association = alerts.findByAlert(event.organizationId(), resolved.alertId());
        if (association.isEmpty()) return Disposition.RESOLUTION_UNMATCHED;
        var linked = association.get();
        if (!linked.getServiceId().equals(resolved.serviceId())) {
            throw new InboxDeliveryFailure(InboxDeliveryFailure.Category.ID_CONFLICT);
        }
        var incident = incidents.lock(event.organizationId(), linked.getIncidentId()).orElseThrow();
        // Recheck after taking the same row lock used by lifecycle and association writes.
        if (Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM alert_event_inbox WHERE organization_id=? AND alert_id=?
                    AND disposition='RESOLUTION_RECORDED')
                """, Boolean.class, event.organizationId(), resolved.alertId()))) {
            return Disposition.RESOLUTION_DUPLICATE;
        }
        String evidence = switch (resolved.resolutionReason()) {
            case SERVICE_RECOVERED -> "Verified service recovery";
            case EXTERNAL_RESOLVED -> "External producer resolution";
            case STATE_RECONCILED -> "Reconciled alert state";
            case MONITORING_PAUSED, MONITORING_RECONFIGURED, SERVICE_DEACTIVATED, INTEGRATION_DISABLED ->
                    "Administrative alert retirement";
        };
        timeline.append(new TimelineEntry(event.organizationId(), incident.getId(),
                EventType.ALERT_RESOLUTION_RECORDED, ActorType.SYSTEM, null,
                evidence + " (" + resolved.resolutionReason() + ") for alert " + resolved.alertId()
                        + " from event " + event.eventId(), resolved.resolvedAt()));
        return Disposition.RESOLUTION_RECORDED;
    }

    private int quarantine(Work work, Failure category) {
        return db.update("""
                WITH changed AS (
                    UPDATE alert_event_inbox SET processing_status='QUARANTINED', quarantined_at=clock_timestamp(),
                        attempts=least(attempts::bigint+1,2147483647), failure_category=?
                    WHERE event_id IN (
                        SELECT event_id FROM alert_event_inbox WHERE event_id=? AND processing_status='PENDING'
                            AND attempts=? AND next_attempt_at <= statement_timestamp() FOR UPDATE SKIP LOCKED
                    )
                    RETURNING event_id, organization_id, quarantined_at, attempts, failure_category
                )
                INSERT INTO alert_event_inbox_recovery_audit
                    (event_id, organization_id, action, quarantined_at, attempts, failure_category)
                SELECT event_id, organization_id, 'QUARANTINED', quarantined_at, attempts, failure_category FROM changed
                """, category.name(), work.id(), work.attempts());
    }

    private boolean scheduleRetry(Work work, Failure category) {
        try {
            boolean quarantine = settings.quarantineEnabled() && work.attempts() >= settings.quarantineAttempts() - 1;
            Integer updated = transaction.execute(status -> quarantine ? quarantine(work, category) : db.update("""
                    UPDATE alert_event_inbox SET attempts=least(attempts::bigint+1,2147483647), failure_category=?,
                        next_attempt_at=clock_timestamp()+?*interval '1 millisecond'
                    WHERE event_id IN (
                        SELECT event_id FROM alert_event_inbox WHERE event_id=? AND processing_status='PENDING'
                            AND attempts=? AND next_attempt_at <= statement_timestamp()
                        FOR UPDATE SKIP LOCKED
                    )
                    """, category.name(), settings.retryDelay(work.attempts()), work.id(), work.attempts()));
            if (updated != null && updated == 1) {
                metrics.counter(METRIC + (quarantine ? "quarantined" : "retries")).increment();
                if (quarantine) LOG.warn("Inbox business event_id={} outcome=quarantined failure_category={}", work.id(), category);
                else LOG.debug("Inbox business event_id={} outcome=retry failure_category={}", work.id(), category);
            }
            return true;
        } catch (RuntimeException failure) {
            LOG.warn("Inbox recovery bookkeeping failed event_id={} outcome=pending", work.id());
            metrics.counter(METRIC + "retry.failures").increment();
            return false;
        }
    }
}
