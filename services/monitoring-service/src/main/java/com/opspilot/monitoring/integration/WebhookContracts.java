package com.opspilot.monitoring.integration;

import java.time.Instant;
import java.util.UUID;
import com.opspilot.monitoring.alert.enums.AlertSeverity;
import com.opspilot.monitoring.alert.enums.AlertStatus;
import jakarta.validation.constraints.*;

public final class WebhookContracts {
    private WebhookContracts() {}
    public enum Type { GENERIC_WEBHOOK }
    public record Create(@NotNull UUID serviceId, @NotBlank @Size(max=150) String name, @NotNull Type type) {}
    public record Integration(UUID id, UUID serviceId, String name, Type type, boolean enabled,
            Instant createdAt, Instant updatedAt, Instant rotatedAt) {}
    public record Issued(Integration integration, String token) {
        @Override public String toString() { return "Issued[redacted]"; }
    }
    public record Event(@NotBlank @Size(max=128) String eventId, @NotBlank @Size(max=200) String conditionKey,
            @Positive long sequence, @NotNull AlertStatus status, @NotNull AlertSeverity severity,
            @NotBlank @Size(max=200) String title, @Size(max=2000) String description, @NotNull Instant occurredAt) {
        @Override public String toString() { return "Event[redacted]"; }
    }
    public record Receipt(UUID deliveryId, String disposition) {}
}
