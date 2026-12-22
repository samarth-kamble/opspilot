package com.opspilot.incident.alert.service;

import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.Supplier;

import com.opspilot.incident.alert.entity.IncidentAlert;
import com.opspilot.incident.alert.repository.IncidentAlertRepository;
import com.opspilot.incident.incident.entity.Incident;
import com.opspilot.incident.timeline.entity.TimelineEntry;
import com.opspilot.incident.timeline.enums.ActorType;
import com.opspilot.incident.timeline.enums.EventType;
import com.opspilot.incident.timeline.repository.TimelineEntryRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class AlertLinks {
    private final TransactionTemplate transaction;
    private final IncidentAlertRepository alerts;
    private final TimelineEntryRepository timeline;

    AlertLinks(PlatformTransactionManager manager, IncidentAlertRepository alerts, TimelineEntryRepository timeline) {
        transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.alerts = alerts;
        this.timeline = timeline;
    }

    // Restart the entire decision after rollback. Never reuse a failed persistence context.
    <T> T write(Supplier<T> operation) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transaction.execute(tx -> operation.get());
            } catch (RuntimeException failure) {
                if (attempt >= 3 || !uniqueViolation(failure)) throw failure;
            }
        }
    }

    private static boolean uniqueViolation(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && "23505".equals(sql.getSQLState())) return true;
        }
        return false;
    }

    IncidentAlert insert(Incident incident, UUID episode, UUID service, UUID actor, String evidence) {
        var link = new IncidentAlert(incident.getOrganizationId(), incident.getId(), episode, service,
                Instant.now().truncatedTo(ChronoUnit.MICROS), actor);
        alerts.insert(link);
        record(incident, actor, EventType.ALERT_LINKED, "Linked alert " + episode + " for service " + service + evidence);
        return link;
    }

    void record(Incident incident, UUID actor, EventType type, String message) {
        timeline.append(new TimelineEntry(incident.getOrganizationId(), incident.getId(), type,
                actor == null ? ActorType.SYSTEM : ActorType.USER, actor, message, Instant.now()));
    }
}
