package com.opspilot.incident.alert.service;

import java.time.Instant;
import java.util.UUID;

import com.opspilot.incident.alert.repository.IncidentAlertRepository;
import com.opspilot.incident.incident.entity.Incident;
import com.opspilot.incident.incident.enums.Severity;
import com.opspilot.incident.incident.repository.IncidentRepository;
import com.opspilot.incident.timeline.enums.EventType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AlertCorrelation {
    private final IncidentRepository incidents;
    private final IncidentAlertRepository alerts;
    private final AlertLinks links;

    public AlertCorrelation(IncidentRepository incidents, IncidentAlertRepository alerts, AlertLinks links) {
        this.incidents = incidents;
        this.alerts = alerts;
        this.links = links;
    }

    public UUID correlate(AlertOpening event) {
        return links.write(() -> apply(event, null).incidentId());
    }

    public enum Effect { CREATED, REUSED, ALREADY_LINKED }

    public record Result(UUID incidentId, Effect effect, boolean escalated) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public Result correlateInTransaction(AlertOpening event, String openingType) {
        return apply(event, openingType);
    }

    private Result apply(AlertOpening event, String openingType) {
        var existing = alerts.findByAlert(event.organizationId(), event.alertId());
        if (existing.isPresent()) return new Result(existing.get().getIncidentId(), Effect.ALREADY_LINKED, false);

        var active = incidents.lockActiveCorrelation(event.organizationId(), event.serviceId());
        // A competing writer may have committed while the row lock was pending.
        existing = alerts.findByAlert(event.organizationId(), event.alertId());
        if (existing.isPresent()) return new Result(existing.get().getIncidentId(), Effect.ALREADY_LINKED, false);

        var severity = event.severity().incidentSeverity();
        var incident = active.orElseGet(() -> open(event, severity));
        boolean escalated = rank(severity) > rank(incident.getSeverity());
        if (escalated) {
            var previous = incident.getSeverity();
            incident.revise(incident.getTitle(), incident.getDescription(), incident.getRootCause(), severity);
            links.record(incident, null, EventType.SEVERITY_CHANGED,
                    "Severity changed from " + previous + " to " + severity + " for alert " + event.alertId());
        }
        links.insert(incident, event.alertId(), event.serviceId(), null,
                " from " + event.source() + " opening " + event.eventId() + " at " + event.occurredAt()
                        + (openingType == null ? "" : " (" + openingType + ")"));
        return new Result(incident.getId(), active.isPresent() ? Effect.REUSED : Effect.CREATED, escalated);
    }

    private Incident open(AlertOpening event, Severity severity) {
        var incident = Incident.correlated(event.organizationId(), event.serviceId(), event.title(),
                "Alert " + event.alertId() + " opened at " + event.occurredAt() + " via " + event.source(),
                severity, Instant.now());
        incidents.insert(incident);
        links.record(incident, null, EventType.INCIDENT_CREATED, "Created from alert " + event.alertId() + " with severity " + severity);
        return incident;
    }

    private static int rank(Severity severity) {
        return switch (severity) {
            case LOW -> 1;
            case MEDIUM -> 2;
            case HIGH -> 3;
            case CRITICAL -> 4;
        };
    }
}
