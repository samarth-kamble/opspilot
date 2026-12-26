package com.opspilot.gateway;

import java.time.Duration;

import com.opspilot.gateway.config.GatewayHttpResilience;
import com.opspilot.gateway.config.GatewayProperties;
import com.opspilot.resilience.HttpResilience.Operation;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.ResourceAccessException;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.*;

@TestPropertySource(properties = {
        "opspilot.http-resilience.window=2", "opspilot.http-resilience.min-calls=2",
        "opspilot.http-resilience.open-ms=800", "opspilot.http-resilience.half-open-calls=1"
})
class GatewayResilienceTests extends GatewayTestSupport {
    @Autowired GatewayProperties properties;

    @BeforeEach
    void initializeUpstreams() {
        incidentStatus = 200;
        validationStatus = 204;
    }

    @Test
    void routeOpensReopensOnFailedTrialAndRecoversWithoutAffectingOtherRoutes() throws Exception {
        try {
            incidentStatus = 409;
            assertThat(callIncident()).isEqualTo(409);
            assertThat(callIncident()).isEqualTo(409);
            assertThat(callIncident()).isEqualTo(409);

            incidentStatus = 502;
            assertThat(callIncident()).isEqualTo(502);
            int count = INCIDENT_REQUESTS.get();
            var rejected = request("POST", INCIDENTS, "{}", "Authorization", "Bearer " + tenantToken(),
                    "Content-Type", "application/json");
            assertThat(rejected.statusCode()).isEqualTo(503);
            assertThat(rejected.headers().firstValue("Retry-After")).contains("5");
            assertThat(rejected.body()).contains("Upstream service is unavailable")
                    .doesNotContain("Incident rejected", SERVICE);
            assertThat(INCIDENT_REQUESTS.get()).isEqualTo(count);
            assertThat(request("GET", "/api/v1/services", null, "Authorization", "Bearer " + tenantToken())
                    .statusCode()).isEqualTo(200);

            Thread.sleep(900);
            assertThat(callIncident()).isEqualTo(502);
            assertThat(callIncident()).isEqualTo(503);
            assertThat(INCIDENT_REQUESTS.get()).isEqualTo(count + 1);
            Thread.sleep(900);
            incidentStatus = 200;
            assertThat(callIncident()).isEqualTo(200);
            assertThat(callIncident()).isEqualTo(200);
        } finally {
            incidentStatus = 200;
        }
    }

    @Test
    void openSessionCircuitFailsClosedWhilePublicIdentityRouteContinues() throws Exception {
        try {
            validationStatus = 503;
            assertThat(callIncident()).isEqualTo(503);
            assertThat(callIncident()).isEqualTo(503);
            int validations = VALIDATIONS.get();
            int calls = INCIDENT_REQUESTS.get();
            validationStatus = 204;
            assertThat(callIncident()).isEqualTo(503);
            assertThat(VALIDATIONS.get()).isEqualTo(validations);
            assertThat(INCIDENT_REQUESTS.get()).isEqualTo(calls);
            assertThat(request("POST", "/api/v1/auth/register", "{}",
                    "Content-Type", "application/json").statusCode()).isEqualTo(201);
            Thread.sleep(900);
            assertThat(callIncident()).isEqualTo(200);
        } finally {
            validationStatus = 204;
        }
    }

    @Test
    void reactiveCapacityIsReleasedOnCancellationAndFailure() {
        var metrics = new SimpleMeterRegistry();
        try {
            var config = new MockEnvironment().withProperty("opspilot.http-resilience.operation-capacity", "1");
            var guard = new GatewayHttpResilience(config, metrics, properties);
            var pending = guard.call(Operation.INCIDENT_ROUTE, permit -> Mono.never()).subscribe();
            assertThatThrownBy(() -> guard.call(Operation.INCIDENT_ROUTE, permit -> Mono.just("unexpected"))
                    .block(Duration.ofSeconds(1))).isInstanceOf(ResourceAccessException.class);
            pending.dispose();
            assertThatThrownBy(() -> guard.call(Operation.INCIDENT_ROUTE, permit ->
                    Mono.error(new java.util.concurrent.TimeoutException())).block(Duration.ofSeconds(1)))
                    .hasRootCauseInstanceOf(java.util.concurrent.TimeoutException.class);
            assertThat(guard.call(Operation.INCIDENT_ROUTE, permit -> {
                permit.status(200);
                return Mono.just("released");
            }).block(Duration.ofSeconds(1))).isEqualTo("released");
            assertThat(metrics.counter("opspilot.http.dependency.outcomes",
                    "operation", "incident_route", "outcome", "timeout").count()).isEqualTo(1);
        } finally {
            metrics.close();
        }
    }

    private int callIncident() throws Exception {
        return request("GET", INCIDENTS, null, "Authorization", "Bearer " + tenantToken()).statusCode();
    }
}
