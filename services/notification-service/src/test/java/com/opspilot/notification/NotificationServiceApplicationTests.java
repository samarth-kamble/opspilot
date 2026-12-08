package com.opspilot.notification;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NotificationServiceApplicationTests {

    @LocalServerPort
    private int port;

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
}
