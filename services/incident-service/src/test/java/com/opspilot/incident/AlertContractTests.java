package com.opspilot.incident;

import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

import com.opspilot.incident.alert.service.AlertOpening;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class AlertContractTests {
    private record Envelope(UUID eventId, String eventType, int schemaVersion, UUID organizationId,
                            String aggregateType, UUID aggregateId, Instant occurredAt, JsonNode payload) {}

    @Test
    void sharedJsonPreservesCorrelationIdentityAndResolutionEvidence() {
        var json = JsonMapper.builder().build();
        var fixtures = Path.of("../../docs/contracts/alert-lifecycle/v1");
        var opened = json.readValue(fixtures.resolve("opened.json").toFile(), Envelope.class);
        var resolved = json.readValue(fixtures.resolve("resolved.json").toFile(), Envelope.class);
        for (var event : java.util.List.of(opened, resolved)) {
            assertThat(event.schemaVersion()).isOne();
            assertThat(event.aggregateType()).isEqualTo("ALERT");
            assertThat(event.aggregateId().toString()).isEqualTo(event.payload().get("alertId").asString());
            assertThat(event.organizationId()).isEqualTo(opened.organizationId());
        }
        assertThat(opened.eventType()).isEqualTo("ALERT_OPENED");
        var payload = opened.payload();
        var input = new AlertOpening(opened.eventId(), opened.organizationId(), opened.aggregateId(),
                UUID.fromString(payload.get("serviceId").asString()), AlertOpening.Level.valueOf(payload.get("severity").asString()),
                payload.get("title").asString(), AlertOpening.Origin.valueOf(payload.get("source").asString()), opened.occurredAt());
        assertThat(input.eventId()).isEqualTo(UUID.fromString("00000000-0000-4000-8000-000000000001"));
        assertThat(input.organizationId()).isEqualTo(UUID.fromString("00000000-0000-4000-8000-000000000003"));
        assertThat(input.occurredAt()).isEqualTo(Instant.parse(payload.get("firstSeenAt").asString()));
        assertThat(resolved.eventType()).isEqualTo("ALERT_RESOLVED");
        assertThat(resolved.eventId()).isNotEqualTo(input.eventId());
        assertThat(resolved.aggregateId()).isEqualTo(input.alertId());
        assertThat(resolved.payload().get("serviceId").asString()).isEqualTo(input.serviceId().toString());
        assertThat(resolved.payload().get("resolutionReason").asString()).isEqualTo("SERVICE_RECOVERED");
        assertThat(resolved.occurredAt()).isEqualTo(Instant.parse(resolved.payload().get("resolvedAt").asString()));
    }
}
