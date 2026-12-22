package com.opspilot.incident.incident.api;

import java.net.URI;
import java.util.UUID;
import java.util.Set;
import org.springframework.util.MultiValueMap;
import com.opspilot.incident.exception.IncidentProblems.Rejected;

import com.opspilot.incident.alert.api.AlertContracts.*;
import com.opspilot.incident.alert.service.AlertAssociation;
import com.opspilot.incident.incident.api.IncidentContracts.*;
import com.opspilot.incident.incident.repository.IncidentFilter;
import com.opspilot.incident.incident.service.IncidentManagement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import static com.opspilot.incident.security.IncidentPrincipal.from;

@RestController
@RequestMapping("/api/v1/incidents")
class IncidentController {
    private static final Set<String> FILTERS = Set.of("page", "size", "status", "severity", "source",
            "assignedTo", "search", "openedFrom", "openedTo");
    private final IncidentManagement service;

    private final AlertAssociation associations;

    IncidentController(IncidentManagement service, AlertAssociation associations) {
        this.associations = associations;
        this.service = service;
    }

    @PostMapping
    ResponseEntity<View> create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Create body) {
        var result = service.create(from(jwt), body);
        return ResponseEntity.created(URI.create("/api/v1/incidents/" + result.id())).body(result);
    }

    @GetMapping
    Page<View> list(@AuthenticationPrincipal Jwt jwt, @Valid @ModelAttribute IncidentFilter filter,
            @RequestParam MultiValueMap<String, String> parameters,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        validate(parameters, FILTERS);
        return service.list(from(jwt), filter, page, size);
    }

    @GetMapping("/{id}")
    View get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return service.get(from(jwt), id);
    }

    @PatchMapping("/{id}")
    View patch(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody Patch body) {
        return service.patch(from(jwt), id, body);
    }

    @PatchMapping("/{id}/status")
    View transition(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody Transition body) {
        return service.transition(from(jwt), id, body);
    }

    @PutMapping("/{id}/assignment")
    View assign(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody Assignment body) {
        return service.assign(jwt, id, body);
    }

    @GetMapping("/{id}/timeline")
    Page<Event> history(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestParam MultiValueMap<String, String> parameters,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        validate(parameters, Set.of("page", "size"));
        return service.history(from(jwt), id, page, size);
    }

    @PostMapping("/{id}/notes")
    @ResponseStatus(HttpStatus.CREATED)
    Event note(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody Note body) {
        return service.note(from(jwt), id, body);
    }

    @GetMapping("/{id}/alerts")
    Page<Reference> alerts(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestParam MultiValueMap<String, String> parameters,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        validate(parameters, Set.of("page", "size"));
        return associations.list(from(jwt), id, page, size);
    }

    @PostMapping("/{id}/alerts")
    ResponseEntity<Reference> associate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @Valid @RequestBody Link body) {
        var result = associations.associate(jwt, id, UUID.fromString(body.alertId()));
        return ResponseEntity.status(result.created() ? 201 : 200).body(result.reference());
    }

    private static void validate(MultiValueMap<String, String> parameters, Set<String> allowed) {
        parameters.forEach((name, values) -> {
            if (!allowed.contains(name) || values.size() != 1 || values.getFirst().isBlank()) {
                throw new Rejected(HttpStatus.BAD_REQUEST, "Invalid query parameters.");
            }
        });
    }
}
