package com.opspilot.monitoring.service.api;

import com.opspilot.monitoring.service.cache.ServiceMetadataCache;

import java.net.URI;
import java.time.Instant;
import java.util.UUID;

import com.opspilot.monitoring.healthstate.enums.HealthStatus;
import com.opspilot.monitoring.security.MonitoringPrincipal;
import com.opspilot.monitoring.service.api.ServiceContracts.*;
import com.opspilot.monitoring.service.enums.ServiceEnvironment;
import com.opspilot.monitoring.service.enums.ServiceType;
import com.opspilot.monitoring.service.management.ServiceManagement;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/services")
class MonitoringServiceController {
    private final ServiceManagement management;
    private final ServiceMetadataCache metadata;

    MonitoringServiceController(ServiceManagement management, ServiceMetadataCache metadata) {
        this.management = management;
        this.metadata = metadata;
    }

    @PostMapping
    ResponseEntity<ServiceView> register(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Registration input) {
        var service = management.register(MonitoringPrincipal.from(jwt), input);
        return ResponseEntity.created(URI.create("/api/v1/services/" + service.id())).body(service);
    }

    @GetMapping
    PageView<ServiceView> list(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) String search,
            @RequestParam(required = false) ServiceEnvironment environment,
            @RequestParam(required = false) ServiceType serviceType, @RequestParam(required = false) HealthStatus status,
            @RequestParam(defaultValue = "false") boolean includeInactive, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return management.list(tenant(jwt), search, environment, serviceType, status, includeInactive, page, size);
    }

    @GetMapping("/{id}")
    ServiceView details(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        var organization = tenant(jwt);
        return metadata.read(organization, id, () -> management.details(organization, id));
    }

    @PatchMapping("/{id}")
    ServiceView update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody Updates input) {
        return management.update(tenant(jwt), id, input);
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> deactivate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        management.deactivate(tenant(jwt), id);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{id}/health-check")
    ConfigurationView configure(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @Valid @RequestBody ConfigurationInput input) {
        return management.configure(tenant(jwt), id, input);
    }

    @GetMapping("/{id}/health-check")
    ConfigurationView configuration(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return management.configuration(tenant(jwt), id);
    }

    @PostMapping("/{id}/pause")
    HealthView pause(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return management.pause(tenant(jwt), id);
    }

    @PostMapping("/{id}/resume")
    HealthView resume(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return management.resume(tenant(jwt), id);
    }

    @GetMapping("/{id}/health")
    HealthView health(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return management.health(tenant(jwt), id);
    }

    @GetMapping("/{id}/health/history")
    PageView<ResultView> history(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return management.history(tenant(jwt), id, from, to, page, size);
    }

    private UUID tenant(Jwt jwt) {
        return MonitoringPrincipal.from(jwt).organizationId();
    }
}
