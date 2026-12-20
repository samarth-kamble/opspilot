package com.opspilot.monitoring.alert.processing;

import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static com.opspilot.monitoring.alert.enums.AlertSource.HEALTH_CHECK;
import static com.opspilot.monitoring.alert.enums.AlertType.SERVICE_UNAVAILABLE;
import static org.assertj.core.api.Assertions.assertThat;

class AlertFingerprintTests {
    @Test
    void canonicalVectorRemainsStableAcrossThreads() {
        var tenant = new UUID(0,1);
        var service = new UUID(0,2);
        String expected = "f59ff1cf00175c9ae35314d7faf4bf2eb3a3766fd08f503ef16ca182aeb03a9c";
        assertThat(IntStream.range(0,100).parallel().mapToObj(i ->
                AlertFingerprint.of(tenant,service,HEALTH_CHECK,SERVICE_UNAVAILABLE)).distinct().toList())
                .containsExactly(expected);
        assertThat(AlertFingerprint.of(service,service,HEALTH_CHECK,SERVICE_UNAVAILABLE)).isNotEqualTo(expected);
        assertThat(AlertFingerprint.of(tenant,tenant,HEALTH_CHECK,SERVICE_UNAVAILABLE)).isNotEqualTo(expected);
    }
}
