package com.opspilot.incident.messaging;

import java.time.Instant;
import java.util.UUID;

import com.opspilot.incident.alert.service.AlertOpening.Level;
import com.opspilot.incident.alert.service.AlertOpening.Origin;
import com.opspilot.incident.messaging.AlertLifecycleEvent.*;
import com.opspilot.incident.messaging.InboxDeliveryFailure.Category;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
final class AlertLifecycleDecoder {
    private static final int MAX_BYTES = 16 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    record Validated(AlertLifecycleEvent event, String envelope) {}

    Validated decode(String key, byte[] value) {
        if (value == null || value.length > MAX_BYTES) throw malformed();
        return parse(key, () -> JSON.readTree(value));
    }

    AlertLifecycleEvent decodeStored(String key, String envelope) {
        return parse(key, () -> JSON.readTree(envelope)).event();
    }

    private Validated parse(String key, java.util.function.Supplier<JsonNode> tree) {
        try {
            JsonNode root = tree.get();
            fields(root, 8);
            var version = root.path("schemaVersion");
            if (!version.isIntegralNumber()) throw malformed();
            if (!version.canConvertToInt() || version.intValue() != 1) throw unsupported();
            Type type = switch (string(root, "eventType")) {
                case "ALERT_OPENED" -> Type.ALERT_OPENED;
                case "ALERT_RESOLVED" -> Type.ALERT_RESOLVED;
                default -> throw unsupported();
            };
            var aggregate = Aggregate.valueOf(string(root, "aggregateType"));
            var occurred = instant(root, "occurredAt");
            var episode = uuid(root, "aggregateId");
            var organization = uuid(root, "organizationId");
            var payload = payload(type, occurred, root.path("payload"));
            if (!episode.equals(payload.alertId())) throw malformed();
            var event = new AlertLifecycleEvent(uuid(root, "eventId"), type, 1, organization,
                    aggregate, episode, occurred, payload);
            if (!(organization + ":" + payload.serviceId()).equals(key)) {
                throw new InboxDeliveryFailure(Category.KEY_MISMATCH);
            }
            return new Validated(event, JSON.writeValueAsString(root));
        } catch (InboxDeliveryFailure failure) {
            throw failure;
        } catch (RuntimeException invalid) {
            throw malformed();
        }
    }

    private static Payload payload(Type type, Instant occurred, JsonNode node) {
        fields(node, type == Type.ALERT_OPENED ? 7 : 8);
        var alertId = uuid(node, "alertId");
        var serviceId = uuid(node, "serviceId");
        var severity = Level.valueOf(string(node, "severity"));
        var source = Origin.valueOf(string(node, "source"));
        var first = instant(node, "firstSeenAt");
        if (type == Type.ALERT_OPENED) {
            var title = string(node, "title");
            if (title.isBlank() || title.codePointCount(0, title.length()) > 200 || !occurred.equals(first)) {
                throw malformed();
            }
            var opening = OpeningType.valueOf(string(node, "openingType"));
            if ((source == Origin.EXTERNAL_WEBHOOK) != (opening == OpeningType.EXTERNAL_FIRING)) throw malformed();
            return new OpenedV1(alertId, serviceId, severity, source, first, title, opening);
        }
        var last = instant(node, "lastSeenAt");
        var resolved = instant(node, "resolvedAt");
        if (last.isBefore(first) || resolved.isBefore(first) || !occurred.equals(resolved)) throw malformed();
        return new ResolvedV1(alertId, serviceId, severity, source, first, last, resolved,
                ResolutionReason.valueOf(string(node, "resolutionReason")));
    }

    private static void fields(JsonNode node, int count) {
        if (node == null || !node.isObject() || node.size() != count) throw malformed();
    }

    private static String string(JsonNode node, String field) {
        var value = node.path(field);
        if (!value.isString() || value.asString().indexOf(0) >= 0) throw malformed();
        return value.asString();
    }

    private static UUID uuid(JsonNode node, String field) {
        var text = string(node, field);
        var value = UUID.fromString(text);
        if (!value.toString().equals(text)) throw malformed();
        return value;
    }

    private static Instant instant(JsonNode node, String field) {
        var value = string(node, field);
        if (!value.endsWith("Z")) throw malformed();
        return Instant.parse(value);
    }

    private static InboxDeliveryFailure malformed() {
        return new InboxDeliveryFailure(Category.MALFORMED);
    }

    private static InboxDeliveryFailure unsupported() {
        return new InboxDeliveryFailure(Category.UNSUPPORTED);
    }
}
