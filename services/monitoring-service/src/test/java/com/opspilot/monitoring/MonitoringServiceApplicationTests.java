package com.opspilot.monitoring;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import com.opspilot.monitoring.messaging.AlertLifecycleKafka;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.junit.jupiter.api.Test;
import com.opspilot.monitoring.support.MonitoringPostgresTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@TestPropertySource(properties = {"monitoring.identity.service-token=", "spring.kafka.bootstrap-servers=127.0.0.1:1"})
class MonitoringServiceApplicationTests extends MonitoringPostgresTest {

    @LocalServerPort
    private int port;

    @Autowired
    private KafkaProperties kafka;

    @Autowired
    private AlertLifecycleKafka lifecycle;

    @Test
    void messagingDefaultsOffAndRejectsInvalidSettings() {
        assertThat(lifecycle.enabled()).isFalse();
        assertThat(lifecycle.topic()).isEqualTo("opspilot.alert.lifecycle.v1");
        assertThat(kafka.getAdmin().isAutoCreate()).isFalse();
        assertThat(kafka.getListener().isAutoStartup()).isFalse();
        org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new AlertLifecycleKafka("invalid topic", false));
        var invalid = new KafkaProperties();
        invalid.setBootstrapServers(java.util.List.of("localhost:99999"));
        org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new AlertLifecycleKafka(lifecycle.topic(), true, invalid));
        var config = kafka.buildProducerProperties();
        assertThat(config.get("acks")).isEqualTo("all");
        assertThat(config.get("enable.idempotence")).isEqualTo("true");
    }

    @Test
    void exposesHealthAndProbesWithoutExposingEnvironment() throws Exception {
        try (HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5)).build()) {
            for (String endpoint : new String[] {"health", "health/liveness", "health/readiness"}) {
                HttpResponse<String> response = get(client, endpoint);
                assertThat(response.statusCode()).as(endpoint).isEqualTo(200);
                var json = JsonMapper.builder().build();
                var health = json.readTree(response.body());
                assertThat(health.get("status")).as(endpoint).isEqualTo(json.readTree("\"UP\""));
                assertThat(health.has("components")).isFalse();
                assertThat(health.has("details")).isFalse();
            }
            assertThat(get(client, "env").statusCode()).isEqualTo(404);
        }
    }

    private HttpResponse<String> get(HttpClient client, String endpoint) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/actuator/" + endpoint))
                .timeout(Duration.ofSeconds(5)).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void missingIdentityCredentialFailsClosedWithoutCallingIdentity() throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/services"))
                .timeout(Duration.ofSeconds(5)).header("Authorization", "Bearer fixture").GET().build();
        try (var client = HttpClient.newHttpClient()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(503);
        }
    }
}
