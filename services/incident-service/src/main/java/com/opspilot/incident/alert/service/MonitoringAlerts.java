package com.opspilot.incident.alert.service;

import com.opspilot.resilience.HttpResilience;
import com.opspilot.resilience.HttpResilience.Operation;

import java.net.URI;
import java.util.Set;
import java.util.UUID;

import com.opspilot.incident.exception.IncidentProblems.Rejected;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
class MonitoringAlerts {
    record Episode(UUID alertId, UUID serviceId) {}

    private final URI origin;
    private final RestClient client;
    private final ObjectMapper json;
    private final boolean secure;

    MonitoringAlerts(@Value("${incident.monitoring-url}") URI origin, Environment environment,
            JdkClientHttpRequestFactory factory, ObjectMapper json, HttpResilience resilience) {
        if (origin.getHost() == null || origin.getRawUserInfo() != null || origin.getRawQuery() != null
                || origin.getRawFragment() != null || !origin.getRawPath().matches("/?")
                || !Set.of("https", "http").contains(origin.getScheme())) {
            throw new IllegalArgumentException("Expected a fixed Monitoring origin.");
        }
        this.origin = origin;
        this.secure = "https".equals(origin.getScheme()) || (environment.matchesProfiles("local-dev")
                && Set.of("localhost", "127.0.0.1", "[::1]").contains(origin.getHost()));
        this.client = RestClient.builder().requestFactory(factory)
                .requestInterceptor(resilience.boundary(Operation.MONITORING_ALERT).interceptor()).build();
        this.json = json;
    }

    Episode detail(Jwt caller, UUID requested) {
        if (!secure) throw unavailable();
        try {
            return client.get().uri(origin.resolve("/api/v1/alerts/" + requested))
                    .headers(headers -> headers.setBearerAuth(caller.getTokenValue()))
                    .exchange((request, response) -> {
                        switch (response.getStatusCode().value()) {
                            case 401 -> throw new Rejected(HttpStatus.UNAUTHORIZED, "Session is no longer active.");
                            case 403, 404 -> throw new Rejected(HttpStatus.NOT_FOUND, "Alert not found.");
                            case 200 -> {
                                byte[] body = response.getBody().readNBytes(65537);
                                if (body.length > 65536) throw unavailable();
                                JsonNode detail = json.readTree(body);
                                var episode = new Episode(uuid(detail.path("id")), uuid(detail.path("serviceId")));
                                if (!requested.equals(episode.alertId())) throw unavailable();
                                return episode;
                            }
                            default -> throw unavailable();
                        }
                    });
        } catch (RestClientException | tools.jackson.core.JacksonException | IllegalArgumentException failure) {
            throw unavailable();
        }
    }

    private static UUID uuid(JsonNode field) {
        if (!field.isString()) throw unavailable();
        UUID value = UUID.fromString(field.asString());
        if (!value.toString().equalsIgnoreCase(field.asString())) throw unavailable();
        return value;
    }

    private static Rejected unavailable() {
        return new Rejected(HttpStatus.SERVICE_UNAVAILABLE, "Alert validation is unavailable.");
    }
}
