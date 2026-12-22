package com.opspilot.incident.alert.service;

import java.util.UUID;

import com.opspilot.incident.alert.api.AlertContracts.Reference;
import com.opspilot.incident.alert.api.AlertContracts.Result;
import com.opspilot.incident.alert.repository.IncidentAlertRepository;
import com.opspilot.incident.exception.IncidentProblems.Rejected;
import com.opspilot.incident.incident.api.IncidentContracts.Page;
import com.opspilot.incident.incident.enums.Status;
import com.opspilot.incident.incident.repository.IncidentRepository;
import com.opspilot.incident.security.IncidentPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AlertAssociation {
    private final IncidentRepository incidents;
    private final IncidentAlertRepository alerts;
    private final AlertLinks links;
    private final MonitoringAlerts monitoring;

    public AlertAssociation(IncidentRepository incidents, IncidentAlertRepository alerts, AlertLinks links,
            MonitoringAlerts monitoring) {
        this.incidents = incidents;
        this.alerts = alerts;
        this.links = links;
        this.monitoring = monitoring;
    }

    public Page<Reference> list(IncidentPrincipal actor, UUID id, int page, int size) {
        incidents.find(actor.organizationId(), id).orElseThrow(AlertAssociation::missing);
        var rows = alerts.page(actor.organizationId(), id, page * size, size, true);
        return Page.of(rows.stream().map(Reference::from).toList(), page, size);
    }

    @Transactional(propagation = Propagation.NEVER)
    public Result associate(Jwt caller, UUID id, UUID alertId) {
        var actor = IncidentPrincipal.from(caller);
        var org = actor.organizationId();
        incidents.find(org, id).orElseThrow(AlertAssociation::missing);
        var episode = monitoring.detail(caller, alertId);
        return links.write(() -> {
            var incident = incidents.lock(org, id).orElseThrow(AlertAssociation::missing);
            var existing = alerts.findByAlert(org, episode.alertId());
            if (existing.isPresent()) {
                var link = existing.get();
                if (!id.equals(link.getIncidentId())) {
                    throw new Rejected(HttpStatus.CONFLICT, "Alert is already associated.");
                }
                return new Result(Reference.from(link), false);
            }
            if (incident.getStatus() == Status.RESOLVED) {
                throw new Rejected(HttpStatus.CONFLICT, "Incident is resolved.");
            }
            var link = links.insert(incident, episode.alertId(), episode.serviceId(), actor.userId(), "");
            return new Result(Reference.from(link), true);
        });
    }

    private static Rejected missing() {
        return new Rejected(HttpStatus.NOT_FOUND, "Incident not found.");
    }
}
