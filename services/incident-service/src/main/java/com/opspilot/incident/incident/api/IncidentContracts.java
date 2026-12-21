package com.opspilot.incident.incident.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.opspilot.incident.incident.entity.Incident;
import com.opspilot.incident.incident.enums.*;
import com.opspilot.incident.timeline.entity.TimelineEntry;
import com.opspilot.incident.timeline.enums.*;
import jakarta.validation.constraints.*;

public final class IncidentContracts {
    private IncidentContracts() {}

    public record Create(@NotBlank @Size(max = 200) String title, @Size(max = 4000) String description,
                         @NotNull Severity severity) {}

    public static final class Patch {
        @Size(max = 200) @Pattern(regexp = "(?Us).*\\S.*")
        @JsonSetter(nulls = Nulls.FAIL)
        public String title;
        @JsonSetter(nulls = Nulls.FAIL)
        public Severity severity;
        @Size(max = 4000) private String description;
        @Size(max = 4000) private String rootCause;
        private boolean descriptionPresent;
        private boolean causePresent;

        @JsonSetter public void setDescription(String value) {
            descriptionPresent = true;
            description = value;
        }

        @JsonSetter public void setRootCause(String value) {
            causePresent = true;
            rootCause = value;
        }

        public String descriptionOr(String existing) { return descriptionPresent ? description : existing; }
        public String causeOr(String existing) { return causePresent ? rootCause : existing; }
    }

    public static final class Transition {
        @NotNull public Status status;
        @Size(max = 4000) @JsonSetter(nulls = Nulls.FAIL) public String resolutionSummary;
        @Size(max = 4000) private String rootCause;
        private boolean causePresent;

        @JsonSetter public void setRootCause(String value) {
            causePresent = true;
            rootCause = value;
        }

        public boolean hasCause() { return causePresent; }
        public String causeOr(String existing) { return causePresent ? rootCause : existing; }
    }

    public record Assignment(@JsonProperty(required = true)
            @Pattern(regexp = "(?i)[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}") String assignedTo) {
        public UUID userId() { return assignedTo == null ? null : UUID.fromString(assignedTo); }
    }

    public record Note(@NotBlank @Size(max = 2000) String message) {}

    public record View(UUID id, UUID organizationId, String title, String description, Severity severity,
                       Status status, Source source, UUID assignedTo, UUID createdBy, Instant openedAt,
                       Instant investigatingAt, Instant mitigatedAt, Instant resolvedAt, String resolutionSummary,
                       String rootCause, Instant createdAt, Instant updatedAt, long version) {
        public static View from(Incident i) {
            return new View(i.getId(), i.getOrganizationId(), i.getTitle(), i.getDescription(), i.getSeverity(),
                    i.getStatus(), i.getSource(), i.getAssignedTo(), i.getCreatedBy(), i.getOpenedAt(),
                    i.getInvestigatingAt(), i.getMitigatedAt(), i.getResolvedAt(), i.getResolutionSummary(),
                    i.getRootCause(), i.getCreatedAt(), i.getUpdatedAt(), i.getVersion());
        }
    }

    public record Event(UUID id, UUID incidentId, EventType eventType, ActorType actorType, UUID actorId,
                        String message, Instant occurredAt, Instant createdAt) {
        public static Event from(TimelineEntry e) {
            return new Event(e.getId(), e.getIncidentId(), e.getEventType(), e.getActorType(), e.getActorId(),
                    e.getMessage(), e.getOccurredAt(), e.getCreatedAt());
        }
    }

    public record Page<T>(List<T> items, int page, int size, boolean hasNext) {
        public static <T> Page<T> of(List<T> rows, int page, int size) {
            return new Page<>(rows.stream().limit(size).toList(), page, size, rows.size() > size);
        }
    }
}
