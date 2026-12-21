package com.opspilot.incident.alert.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "incident_alerts")
public class IncidentAlert {
    @Id
    @GeneratedValue
    private UUID id;

    private UUID organizationId;

    private UUID incidentId;

    private UUID alertId;

    private UUID serviceId;

    private Instant linkedAt;

    private UUID linkedBy;

    protected IncidentAlert() {
    }

    public IncidentAlert(UUID organizationId,
            UUID incidentId,
            UUID alertId,
            UUID serviceId,
            Instant linkedAt,
            UUID linkedBy) {
        this.organizationId = organizationId;
        this.incidentId = incidentId;
        this.alertId = alertId;
        this.serviceId = serviceId;
        this.linkedAt = linkedAt;
        this.linkedBy = linkedBy;
    }

    public UUID getId() {
        return id;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public UUID getIncidentId() {
        return incidentId;
    }

    public UUID getAlertId() {
        return alertId;
    }

    public UUID getServiceId() {
        return serviceId;
    }

    public Instant getLinkedAt() {
        return linkedAt;
    }

    public UUID getLinkedBy() {
        return linkedBy;
    }
}
