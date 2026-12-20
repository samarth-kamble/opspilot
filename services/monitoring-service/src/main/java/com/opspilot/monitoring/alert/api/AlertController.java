package com.opspilot.monitoring.alert.api;

import java.time.Instant;
import java.util.UUID;
import com.opspilot.monitoring.alert.api.AlertContracts.*;
import com.opspilot.monitoring.alert.enums.*;
import com.opspilot.monitoring.alert.management.AlertManagement;
import com.opspilot.monitoring.security.MonitoringPrincipal;
import com.opspilot.monitoring.service.api.ServiceContracts.PageView;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/alerts")
class AlertController {
    private final AlertManagement alerts;

    AlertController(AlertManagement alerts) { this.alerts = alerts; }

    @GetMapping
    PageView<AlertView> list(@AuthenticationPrincipal Jwt jwt, @RequestParam(required=false) AlertStatus status,
            @RequestParam(required=false) AlertSeverity severity, @RequestParam(required=false) UUID serviceId,
            @RequestParam(required=false) AlertSource source, @RequestParam(required=false) Boolean acknowledged,
            @RequestParam(required=false) Instant from, @RequestParam(required=false) Instant to,
            @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size,
            @RequestParam(defaultValue="firstSeenAt,desc") String sort) {
        return alerts.list(tenant(jwt),new Filters(status,severity,serviceId,source,acknowledged,from,to),page,size,sort);
    }

    @GetMapping("/{alertId}")
    Detail detail(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID alertId) {
        return alerts.detail(tenant(jwt),alertId);
    }

    @GetMapping("/{alertId}/occurrences")
    PageView<Occurrence> occurrences(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID alertId,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
            @RequestParam(defaultValue="observedAt,desc") String sort) {
        return alerts.occurrences(tenant(jwt),alertId,page,size,sort);
    }

    @PostMapping("/{alertId}/acknowledge")
    Detail acknowledge(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID alertId) {
        return alerts.acknowledge(MonitoringPrincipal.from(jwt),alertId,true);
    }

    @PostMapping("/{alertId}/unacknowledge")
    Detail unacknowledge(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID alertId) {
        return alerts.acknowledge(MonitoringPrincipal.from(jwt),alertId,false);
    }

    private UUID tenant(Jwt jwt) { return MonitoringPrincipal.from(jwt).organizationId(); }
}
