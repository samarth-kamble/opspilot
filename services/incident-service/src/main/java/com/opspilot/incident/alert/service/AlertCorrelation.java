package com.opspilot.incident.alert.service;

import java.time.Instant;
import java.util.UUID;

import com.opspilot.incident.alert.repository.IncidentAlertRepository;
import com.opspilot.incident.incident.entity.Incident;
import com.opspilot.incident.incident.enums.Severity;
import com.opspilot.incident.incident.repository.IncidentRepository;
import com.opspilot.incident.timeline.enums.EventType;
import org.springframework.stereotype.Service;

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
        return links.write(() -> apply(event));
    }

    private UUID apply(AlertOpening event) {
        var existing = alerts.findByAlert(event.organizationId(), event.alertId());
        if (existing.isPresent()) return existing.get().getIncidentId();

        var active = incidents.lockActiveCorrelation(event.organizationId(), event.serviceId());
        // A competing writer may have committed while the row lock was pending.
        existing = alerts.findByAlert(event.organizationId(), event.alertId());
        if (existing.isPresent()) return existing.get().getIncidentId();

        var severity = event.severity().incidentSeverity();
        var incident = active.orElseGet(() -> open(event, severity));
        if (rank(severity) > rank(incident.getSeverity())) {
            var previous = incident.getSeverity();
            incident.revise(incident.getTitle(), incident.getDescription(), incident.getRootCause(), severity);
            links.record(incident, null, EventType.SEVERITY_CHANGED,
                    "Severity changed from " + previous + " to " + severity + " for alert " + event.alertId());
        }
        links.insert(incident, event.alertId(), event.serviceId(), null,
                " from " + event.source() + " opening " + event.eventId() + " at " + event.occurredAt());
        return incident.getId();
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
