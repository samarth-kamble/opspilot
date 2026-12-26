package com.opspilot.incident.messaging;

import java.nio.file.Files;
import java.nio.file.Path;

import com.opspilot.incident.messaging.InboxDeliveryFailure.Category;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.*;

class AlertLifecycleDecoderTests {
    private static final String KEY = "00000000-0000-4000-8000-000000000003:00000000-0000-4000-8000-000000000005";
    private final AlertLifecycleDecoder decoder = new AlertLifecycleDecoder();

    @Test
    void rejectsMalformedUnsupportedAndMisroutedEvents() throws Exception {
        String json = Files.readString(Path.of("../../docs/contracts/alert-lifecycle/v1/opened.json"));
        assertThat(decoder.decode(KEY, json.getBytes(UTF_8)).event().payload())
                .isInstanceOf(AlertLifecycleEvent.OpenedV1.class);
        rejects(KEY, json.replace("\"schemaVersion\": 1", "\"schemaVersion\": 2"), Category.UNSUPPORTED);
        rejects(KEY, json.replace("ALERT_OPENED", "ALERT_REOPENED"), Category.UNSUPPORTED);
        rejects(KEY, json.replace("HIGH", "EXTREME"), Category.MALFORMED);
        rejects(KEY, json.replace("SERVICE_DOWN", "EXTERNAL_FIRING"), Category.MALFORMED);
        rejects(KEY, json.replace("\"occurredAt\": \"2026-12-20T10:00:00Z\"", "\"occurredAt\": \"2026-12-20T10:00:01Z\""), Category.MALFORMED);
        rejects(KEY, json.replace("\"eventId\":", "\"eventId\": \"duplicate\", \"eventId\":"), Category.MALFORMED);
        rejects(KEY, json + "{}", Category.MALFORMED);
        rejects(KEY, " ".repeat(17000), Category.MALFORMED);
        rejects(null, json, Category.KEY_MISMATCH);
        rejects(KEY.replace("0005", "0006"), json, Category.KEY_MISMATCH);
    }

    private void rejects(String key, String json, Category category) {
        assertThatThrownBy(() -> decoder.decode(key, json.getBytes(UTF_8)))
                .isInstanceOfSatisfying(InboxDeliveryFailure.class,
                        failure -> assertThat(failure.category()).isEqualTo(category));
    }
}
