package com.opspilot.incident.alert.api;

import java.time.Instant;
import java.util.UUID;

import com.opspilot.incident.alert.entity.IncidentAlert;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public final class AlertContracts {
    private AlertContracts() {}

    public record Link(@NotNull @Pattern(regexp = "(?i)[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}") String alertId) {}

    public record Reference(UUID id, UUID incidentId, UUID alertId, UUID serviceId, Instant linkedAt, UUID linkedBy) {
        public static Reference from(IncidentAlert link) {
            return new Reference(link.getId(), link.getIncidentId(), link.getAlertId(), link.getServiceId(),
                    link.getLinkedAt(), link.getLinkedBy());
        }
    }

    public record Result(Reference reference, boolean created) {}
}
