package com.opspilot.monitoring.healthcheck.execution;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import com.opspilot.monitoring.healthcheck.enums.HealthCheckMethod;
import com.opspilot.monitoring.support.MonitoringPostgresTest;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@EnabledIfEnvironmentVariable(named = "OPSPILOT_SIMULATOR_JAR", matches = ".+")
@ActiveProfiles("local-dev")
@DirtiesContext
class SimulatorMonitoringTests extends MonitoringPostgresTest {
    private static final InetAddress LOOPBACK = InetAddress.ofLiteral("127.0.0.1");
    private static final String HOST = "simulator.example.test";
    private static final String FIXTURE_TOKEN = UUID.randomUUID().toString();
    private static final String SERVICE_CREDENTIAL = UUID.randomUUID().toString();
    private static final UUID TENANT = UUID.randomUUID();
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3)).build();
    private static Process simulator;
    private static int simulatorPort;
    private static HttpServer identity;

    @LocalServerPort private int monitoringPort;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void simulatorProperties(DynamicPropertyRegistry properties) {
        useIsolatedSchema(properties, "scheduler_simulator");
        simulatorPort = startSimulator();
        identity = startIdentityFixture();
        properties.add("monitoring.alert.processor-enabled", () -> true);
        properties.add("monitoring.alert.poll-ms", () -> 100);
        properties.add("monitoring.scheduler.enabled", () -> true);
        properties.add("monitoring.scheduler.poll-interval-ms", () -> 100);
        properties.add("monitoring.scheduler.concurrency", () -> 3);
        properties.add("monitoring.checks.development-allowlist", () -> HOST + ":" + simulatorPort);
        properties.add("monitoring.identity.base-url", () -> "http://127.0.0.1:" + identity.getAddress().getPort());
        properties.add("monitoring.identity.service-token", () -> SERVICE_CREDENTIAL);
    }

    @TestConfiguration
    static class Fixtures {
        @Bean
        @Primary
        HttpHealthCheckExecutor simulatorExecutor(OutboundDestinationPolicy policy) {
            return new HttpHealthCheckExecutor(policy, host -> {
                if (!HOST.equals(host)) throw new java.net.UnknownHostException();
                return List.of(LOOPBACK);
            }, HttpHealthCheckExecutor.MAX_IN_FLIGHT);
        }

        @Bean
        @Primary
        JwtDecoder simulatorTokenDecoder() {
            String user = UUID.randomUUID().toString();
            return token -> {
                if (!FIXTURE_TOKEN.equals(token)) throw new JwtException("Unknown test token.");
                return Jwt.withTokenValue(token).header("alg", "RS256").subject(user)
                        .claim("org_id", TENANT.toString()).claim("role", "OWNER").build();
            };
        }
    }

    @Test
    void observesFailuresLatencyRecoveryAndLifecycleAgainstTheStandaloneSimulator() throws Exception {
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo("scheduler_simulator");
        String payment = register("payment");
        String order = register("order");
        String inventory = register("inventory");

        configure(payment, "payment", "GET");
        configure(order, "order", "HEAD");
        configure(inventory, "inventory", "GET");
        verify(payment, 1, "HEALTHY", "SUCCESS", 200, null);
        verify(order, 1, "HEALTHY", "SUCCESS", 200, null);
        verify(inventory, 1, "HEALTHY", "SUCCESS", 200, null);

        scenario("payment", Map.of("scenario", "INTERNAL_ERROR"));
        due(payment);
        verify(payment, 2, "DEGRADED", "TARGET_FAILURE", 500, "HTTP_ERROR");
        scenario("payment", Map.of("scenario", "UNAVAILABLE"));
        due(payment);
        verify(payment, 3, "DOWN", "TARGET_FAILURE", 503, "HTTP_ERROR");
        assertThat(health(payment).get("consecutiveFailures").asInt()).isEqualTo(2);
        assertThat(health(order).get("status").asString()).isEqualTo("HEALTHY");

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(jdbc.queryForList(
                "select status from alerts where service_id=?",String.class,id(payment))).containsExactly("FIRING"));
        var alert = monitor("GET","/api/v1/alerts?serviceId="+id(payment),null,200).get("items").get(0);
        String alertPath = "/api/v1/alerts/"+alert.get("id").asString();
        assertThat(monitor("GET",alertPath,null,200).get("opening").get("eventType").asString()).isEqualTo("SERVICE_DOWN");
        assertThat(monitor("POST",alertPath+"/acknowledge",null,200).get("acknowledged").asBoolean()).isTrue();
        due(payment);
        verify(payment, 4, "DOWN", "TARGET_FAILURE", 503, "HTTP_ERROR");
        scenario("payment", Map.of("scenario", "HEALTHY"));
        due(payment);
        verify(payment, 5, "DOWN", "SUCCESS", 200, null);
        assertThat(health(payment).get("consecutiveSuccesses").asInt()).isEqualTo(1);
        due(payment);
        verify(payment, 6, "HEALTHY", "SUCCESS", 200, null);
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(jdbc.queryForList(
                "select resolution_reason from alerts where service_id=? and status='RESOLVED' and occurrence_count=1",
                String.class,id(payment))).containsExactly("SERVICE_RECOVERED"));
        assertThat(jdbc.queryForList("select event_type from alert_occurrences where service_id=?",String.class,id(payment)))
                .containsExactlyInAnyOrder("SERVICE_DOWN","SERVICE_RECOVERED");

        var evidence = monitor("GET",alertPath+"/occurrences?size=1",null,200);
        assertThat(evidence.get("hasNext").asBoolean()).isTrue();
        assertThat(evidence.get("items").get(0).get("eventType").asString()).isEqualTo("SERVICE_RECOVERED");
        assertThat(monitor("GET",alertPath+"/occurrences?page=1&size=1",null,200).get("items").get(0)
                .get("httpStatusCode").asInt()).isEqualTo(503);
        for (String action : List.of("acknowledge","unacknowledge"))
            monitor("POST",alertPath+"/"+action,null,409);

        scenario("inventory", Map.of("scenario", "SLOW", "delayMs", 400));
        due(inventory);
        assertThat(verify(inventory, 2, "HEALTHY", "SUCCESS", 200, null).get("responseTimeMs").asLong())
                .isGreaterThanOrEqualTo(390);
        scenario("inventory", Map.of("scenario", "TIMEOUT", "delayMs", 31000));
        due(inventory);
        assertThat(verify(inventory, 3, "DEGRADED", "TARGET_FAILURE", null, "TIMEOUT").get("responseTimeMs").asLong())
                .isGreaterThanOrEqualTo(1400);

        scenario("order", Map.of("scenario", "INTERMITTENT", "sequence", List.of("HEALTHY", "UNAVAILABLE", "HEALTHY")));
        due(order);
        verify(order, 2, "HEALTHY", "SUCCESS", 200, null);
        due(order);
        verify(order, 3, "DEGRADED", "TARGET_FAILURE", 503, "HTTP_ERROR");
        due(order);
        verify(order, 4, "HEALTHY", "SUCCESS", 200, null);
        assertThat(health(inventory).get("status").asString()).isEqualTo("DEGRADED");
        assertThat(health(payment).get("status").asString()).isEqualTo("HEALTHY");

        monitor("POST", payment + "/pause", null, 200);
        scenario("payment", Map.of("scenario", "UNAVAILABLE"));
        assertStopped(payment, 6);
        monitor("POST", payment + "/resume", null, 200);
        verify(payment, 7, "DEGRADED", "TARGET_FAILURE", 503, "HTTP_ERROR");
        monitor("DELETE", payment, null, 204);
        assertStopped(payment, 7);

        var stored = jdbc.queryForList("select distinct error_message from health_check_results where error_message is not null",
                String.class);
        assertThat(stored).containsExactlyInAnyOrder(
                "Health check deadline exceeded.", "Health check response was unsuccessful.");
        var active = jdbc.queryForObject("select is_active from services where id = ?", Boolean.class, id(payment));
        assertThat(active).isFalse();
    }

    @Test
    void productionOutboundPolicyRejectsTheSimulatorBeforeConnecting() throws Exception {
        long before = simulator("GET", "/control/services/payment", null).get("requestCount").asLong();
        var policy = new OutboundDestinationPolicy(false, "");
        try (var executor = new HttpHealthCheckExecutor(policy, host -> List.of(LOOPBACK), 1)) {
            var result = executor.execute(new HttpHealthCheckExecutor.Request(endpoint("payment"),
                    HealthCheckMethod.GET, 200, 299, 1500)).block(Duration.ofSeconds(4));
            assertThat(result.kind()).isEqualTo(HealthCheckOutcome.Kind.SECURITY_REJECTED);
            assertThat(result.errorCategory()).isEqualTo(HealthCheckOutcome.ErrorCategory.SECURITY_BLOCKED);
        }
        assertThat(simulator("GET", "/control/services/payment", null).get("requestCount").asLong()).isEqualTo(before);
    }

    private String register(String service) throws Exception {
        var created = monitor("POST", "/api/v1/services", Map.of("name", service + " simulator", "slug", service,
                "environment", "TEST", "serviceType", "HTTP_API"), 201);
        String path = "/api/v1/services/" + created.get("id").asString();
        assertThat(health(path).get("status").asString()).isEqualTo("UNKNOWN");
        return path;
    }

    private void configure(String path, String service, String method) throws Exception {
        monitor("PUT", path + "/health-check", Map.of("endpointUrl", endpoint(service), "method", method,
                "expectedStatusMin", 200, "expectedStatusMax", 200, "intervalSeconds", 60,
                "timeoutMs", 1500, "failureThreshold", 2, "recoveryThreshold", 2), 200);
    }

    private static String endpoint(String service) {
        return "http://" + HOST + ":" + simulatorPort + "/services/" + service + "/health";
    }

    private void due(String path) {
        // Advance the fixture due time. Polling, claiming, execution and completion remain automatic.
        jdbc.update("update health_check_configs set next_check_at = clock_timestamp() where service_id = ?", id(path));
    }

    private static UUID id(String path) {
        return UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
    }

    private JsonNode verify(String path, int count, String status, String kind, Integer code, String error) throws Exception {
        await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
            assertThat(history(path).size()).isEqualTo(count);
            assertThat(health(path).get("status").asString()).isEqualTo(status);
        });
        var newest = history(path).get(0);
        assertThat(newest.get("outcomeKind").asString()).isEqualTo(kind);
        assertThat(newest.get("executionId").asString()).isNotBlank();
        assertThat(newest.get("configurationRevision").asLong()).isPositive();
        if (code == null) assertThat(newest.get("statusCode").isNull()).isTrue();
        else assertThat(newest.get("statusCode").asInt()).isEqualTo(code);
        if (error == null) assertThat(newest.get("errorType").isNull()).isTrue();
        else assertThat(newest.get("errorType").asString()).isEqualTo(error);
        assertThat(newest.has("errorMessage")).isFalse();
        return newest;
    }

    private void assertStopped(String path, int count) {
        var clearLease = """
                select not is_enabled and next_check_at is null and active_execution_id is null
                from health_check_configs where service_id = ?
                """;
        await().during(Duration.ofMillis(400)).atMost(Duration.ofSeconds(3)).untilAsserted(() -> {
            assertThat(jdbc.queryForObject(clearLease, Boolean.class, id(path))).isTrue();
            assertThat(health(path).get("status").asString()).isEqualTo("PAUSED");
            assertThat(history(path).size()).isEqualTo(count);
        });
    }

    private JsonNode health(String path) throws Exception {
        return monitor("GET", path + "/health", null, 200);
    }

    private JsonNode history(String path) throws Exception {
        return monitor("GET", path + "/health/history", null, 200).get("items");
    }

    private void scenario(String service, Map<String, ?> settings) throws Exception {
        simulator("PUT", "/control/services/" + service + "/scenario", settings);
    }

    private JsonNode monitor(String method, String path, Object value, int status) throws Exception {
        return request(monitoringPort, method, path, value, FIXTURE_TOKEN, status);
    }

    private JsonNode simulator(String method, String path, Object value) throws Exception {
        return request(simulatorPort, method, path, value, null, 200);
    }

    private JsonNode request(int port, String method, String path, Object value, String token, int status) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(4)).header("Content-Type", "application/json")
                .method(method, value == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(value)));
        if (token != null) builder.header("Authorization", "Bearer " + token);
        var response = HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s", method, path).isEqualTo(status);
        return response.body().isEmpty() ? null : json.readTree(response.body());
    }

    private static int startSimulator() {
        Path jar = Path.of(System.getenv("OPSPILOT_SIMULATOR_JAR"));
        if (!Files.isRegularFile(jar)) throw new IllegalStateException("Build the simulator JAR before running this test.");
        try {
            simulator = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-jar", jar.toAbsolutePath().toString(), "--server.port=0", "--spring.main.banner-mode=off")
                    .redirectErrorStream(true).start();
            var port = new CompletableFuture<Integer>();
            Pattern started = Pattern.compile("Tomcat started on port (\\d+)");
            Thread.startVirtualThread(() -> {
                try (var reader = new BufferedReader(new InputStreamReader(simulator.getInputStream(), StandardCharsets.UTF_8))) {
                    for (String line; (line = reader.readLine()) != null;) {
                        var match = started.matcher(line);
                        if (match.find()) port.complete(Integer.parseInt(match.group(1)));
                    }
                    port.completeExceptionally(new IllegalStateException("The simulator exited before listening."));
                } catch (IOException failure) {
                    port.completeExceptionally(failure);
                }
            });
            return port.get(20, TimeUnit.SECONDS);
        } catch (Exception failure) {
            stopSimulator();
            throw new IllegalStateException("Could not launch the standalone simulator.", failure);
        }
    }

    private static HttpServer startIdentityFixture() {
        try {
            var server = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
            server.createContext("/internal/v1/identity/sessions/validate", exchange -> {
                try (exchange) {
                    var headers = exchange.getRequestHeaders();
                    boolean valid = "POST".equals(exchange.getRequestMethod())
                            && SERVICE_CREDENTIAL.equals(headers.getFirst("X-OpsPilot-Service-Credential"))
                            && ("Bearer " + FIXTURE_TOKEN).equals(headers.getFirst("Authorization"));
                    exchange.sendResponseHeaders(valid ? 204 : 401, -1);
                }
            });
            server.start();
            return server;
        } catch (IOException failure) {
            stopSimulator();
            throw new IllegalStateException("Could not start Identity fixture.", failure);
        }
    }

    @AfterAll
    static void closeFixtures() {
        if (identity != null) identity.stop(0);
        HTTP.shutdownNow();
        stopSimulator();
    }

    private static void stopSimulator() {
        if (simulator == null) return;
        simulator.destroy();
        try {
            if (!simulator.waitFor(5, TimeUnit.SECONDS)) simulator.destroyForcibly().waitFor(3, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            simulator.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }
}
