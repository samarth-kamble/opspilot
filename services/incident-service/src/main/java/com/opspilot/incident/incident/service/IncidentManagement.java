package com.opspilot.incident.incident.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Objects;
import java.util.UUID;

import com.opspilot.incident.exception.IncidentProblems.Rejected;
import com.opspilot.incident.incident.api.IncidentContracts.*;
import com.opspilot.incident.incident.entity.Incident;
import com.opspilot.incident.incident.enums.Source;
import com.opspilot.incident.incident.enums.Status;
import com.opspilot.incident.incident.repository.IncidentFilter;
import com.opspilot.incident.incident.repository.IncidentRepository;
import com.opspilot.incident.security.AssigneeValidator;
import com.opspilot.incident.security.IncidentPrincipal;
import com.opspilot.incident.timeline.entity.TimelineEntry;
import com.opspilot.incident.timeline.enums.ActorType;
import com.opspilot.incident.timeline.enums.EventType;
import com.opspilot.incident.timeline.repository.TimelineEntryRepository;
import jakarta.persistence.EntityManager;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import static com.opspilot.incident.timeline.enums.EventType.*;

@Service
public class IncidentManagement {
    private final IncidentRepository incidents;
    private final TimelineEntryRepository timeline;
    private final AssigneeValidator assignees;
    private final TransactionTemplate transaction;
    private final EntityManager database;

    public IncidentManagement(IncidentRepository incidents, TimelineEntryRepository timeline,
            AssigneeValidator assignees, TransactionTemplate transaction, EntityManager database) {
        this.incidents = incidents;
        this.timeline = timeline;
        this.assignees = assignees;
        this.transaction = transaction;
        this.database = database;
    }

    @Transactional
    public View create(IncidentPrincipal actor, Create request) {
        var incident = new Incident(actor.organizationId(), request.title(), request.description(),
                request.severity(), Source.MANUAL, actor.userId(), now());
        incidents.insert(incident);
        record(actor, incident, INCIDENT_CREATED, "Incident opened with severity " + request.severity());
        return persisted(incident);
    }

    public View get(IncidentPrincipal actor, UUID id) {
        return View.from(find(actor, id));
    }

    public Page<View> list(IncidentPrincipal actor, IncidentFilter filter, int page, int size) {
        if ((filter.openedFrom() != null && filter.openedTo() != null
                && !filter.openedFrom().isBefore(filter.openedTo()))
                || (filter.search() != null && filter.search().isBlank())) {
            throw new Rejected(HttpStatus.BAD_REQUEST, "Invalid search or date range.");
        }
        var rows = incidents.search(actor.organizationId(), filter, page * size, size);
        return Page.of(rows.stream().map(View::from).toList(), page, size);
    }

    @Transactional
    public View patch(IncidentPrincipal actor, UUID id, Patch request) {
        var incident = lock(actor, id);
        requireMutable(incident);
        var title = Objects.requireNonNullElse(request.title, incident.getTitle());
        var description = request.descriptionOr(incident.getDescription());
        var cause = request.causeOr(incident.getRootCause());
        var severity = Objects.requireNonNullElse(request.severity, incident.getSeverity());
        var changed = new ArrayList<String>();
        if (!title.equals(incident.getTitle())) changed.add("title");
        if (!Objects.equals(description, incident.getDescription())) changed.add("description");
        if (!Objects.equals(cause, incident.getRootCause())) changed.add("root cause");
        if (!changed.isEmpty()) record(actor, incident, INCIDENT_UPDATED, "Updated " + String.join(", ", changed));
        if (severity != incident.getSeverity()) {
            record(actor, incident, SEVERITY_CHANGED, "Severity changed from " + incident.getSeverity() + " to " + severity);
        }
        incident.revise(title, description, cause, severity);
        return persisted(incident);
    }

    @Transactional
    public View transition(IncidentPrincipal actor, UUID id, Transition request) {
        var incident = lock(actor, id);
        var current = incident.getStatus();
        var next = request.status;
        var cause = request.causeOr(incident.getRootCause());
        if (current == next) {
            if ((request.resolutionSummary != null && !request.resolutionSummary.equals(incident.getResolutionSummary()))
                    || !Objects.equals(cause, incident.getRootCause())) {
                throw new Rejected(HttpStatus.CONFLICT, "Repeated transition contains conflicting metadata.");
            }
            return View.from(incident);
        }
        if (!incident.canAdvanceTo(next)) throw new Rejected(HttpStatus.CONFLICT, "Invalid incident transition.");
        boolean resolving = next == Status.RESOLVED;
        if (resolving && (request.resolutionSummary == null || request.resolutionSummary.isBlank())) {
            throw new Rejected(HttpStatus.BAD_REQUEST, "Resolution requires a summary.");
        }
        if (!resolving && (request.resolutionSummary != null || request.hasCause())) {
            throw new Rejected(HttpStatus.BAD_REQUEST, "Resolution fields require RESOLVED.");
        }
        incident.advance(next, now(), request.resolutionSummary, cause);
        record(actor, incident, resolving ? INCIDENT_RESOLVED : STATUS_CHANGED, "Status changed from " + current + " to " + next);
        return persisted(incident);
    }

    @Transactional(propagation = Propagation.NEVER)
    public View assign(Jwt caller, UUID id, Assignment request) {
        var actor = IncidentPrincipal.from(caller);
        var target = request.userId();
        requireMutable(find(actor, id));
        if (target != null) assignees.requireEligible(caller, target);
        return transaction.execute(tx -> {
            var incident = lock(actor, id);
            requireMutable(incident);
            if (Objects.equals(target, incident.getAssignedTo())) return View.from(incident);
            String message = target == null ? "Unassigned " + incident.getAssignedTo() : "Assigned to " + target;
            incident.assign(target);
            record(actor, incident, target == null ? UNASSIGNED : ASSIGNED, message);
            return persisted(incident);
        });
    }

    public Page<Event> history(IncidentPrincipal actor, UUID id, int page, int size) {
        find(actor, id);
        var rows = timeline.page(actor.organizationId(), id, page * size, size, true);
        return Page.of(rows.stream().map(Event::from).toList(), page, size);
    }

    @Transactional
    public Event note(IncidentPrincipal actor, UUID id, Note request) {
        var entry = record(actor, lock(actor, id), NOTE_ADDED, request.message());
        database.flush();
        return Event.from(entry);
    }

    private Incident find(IncidentPrincipal actor, UUID id) {
        return incidents.find(actor.organizationId(), id).orElseThrow(IncidentManagement::missing);
    }

    private Incident lock(IncidentPrincipal actor, UUID id) {
        return incidents.lock(actor.organizationId(), id).orElseThrow(IncidentManagement::missing);
    }

    private static Rejected missing() {
        return new Rejected(HttpStatus.NOT_FOUND, "Incident not found.");
    }

    private static void requireMutable(Incident incident) {
        if (incident.getStatus() == Status.RESOLVED) throw new Rejected(HttpStatus.CONFLICT, "Incident is resolved.");
    }

    private TimelineEntry record(IncidentPrincipal actor, Incident incident, EventType type, String message) {
        var entry = new TimelineEntry(actor.organizationId(), incident.getId(), type, ActorType.USER,
                actor.userId(), message, now());
        timeline.append(entry);
        return entry;
    }

    private View persisted(Incident incident) {
        database.flush();
        database.refresh(incident);
        return View.from(incident);
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }
}
