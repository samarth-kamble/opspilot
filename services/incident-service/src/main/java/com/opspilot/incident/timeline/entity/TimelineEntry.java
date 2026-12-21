package com.opspilot.incident.timeline.entity;

import com.opspilot.incident.timeline.enums.ActorType;
import com.opspilot.incident.timeline.enums.EventType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "incident_timeline")
public class TimelineEntry {
    @Id
    @GeneratedValue
    private UUID id;

    private UUID organizationId;

    private UUID incidentId;

    @Enumerated(EnumType.STRING)
    private EventType eventType;

    @Enumerated(EnumType.STRING)
    private ActorType actorType;

    private UUID actorId;

    @Column(length = 2000)
    private String message;

    private Instant occurredAt;

    @CreationTimestamp
    private Instant createdAt;

    protected TimelineEntry() {
    }

    public TimelineEntry(UUID organizationId,
            UUID incidentId,
            EventType eventType,
            ActorType actorType,
            UUID actorId,
            String message,
            Instant occurredAt) {
        this.organizationId = organizationId;
        this.incidentId = incidentId;
        this.eventType = eventType;
        this.actorType = actorType;
        this.actorId = actorId;
        this.message = message;
        this.occurredAt = occurredAt;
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

    public EventType getEventType() {
        return eventType;
    }

    public ActorType getActorType() {
        return actorType;
    }

    public UUID getActorId() {
        return actorId;
    }

    public String getMessage() {
        return message;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
