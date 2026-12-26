package com.opspilot.incident;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import com.opspilot.incident.alert.service.AlertOpening;
import com.opspilot.incident.alert.service.AlertCorrelation;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles("local-dev")
class IncidentApiTests extends IncidentPostgresTest {
    private static final String INCIDENTS = "/api/v1/incidents";
    private static final String ISSUER = "https://identity.example.test";
    private static final String AUDIENCE = "opspilot-api";
    private static final String SERVICE_CREDENTIAL = UUID.randomUUID().toString();
    private static final RSAKey KEY = key();
    private static final AtomicInteger VALIDATION_STATUS = new AtomicInteger(204);
    private static final AtomicInteger VALIDATIONS = new AtomicInteger();
    private static final AtomicInteger ELIGIBILITY = new AtomicInteger(204);
    private static final AtomicInteger MONITORING_CALLS = new AtomicInteger();
    private static volatile int monitoringStatus;
    private static volatile String monitoringBody;
    private static volatile String forwarded;
    private static volatile UUID serviceId;
    private static final HttpServer MONITORING = monitoring();
    private static final HttpServer IDENTITY = identity();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    @LocalServerPort private int port;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AlertCorrelation correlation;

    @Test
    @org.springframework.test.annotation.DirtiesContext(methodMode = org.springframework.test.annotation.DirtiesContext.MethodMode.AFTER_METHOD)
    void openMonitoringCircuitDoesNotBlockLocalIncidentReads() throws Exception {
        String incident = create();
        var body = Map.of("alertId", UUID.randomUUID());
        monitoringStatus = 503;
        for (int attempt = 0; attempt < 20; attempt++) call(503, "POST", incident + "/alerts", body);
        int requests = MONITORING_CALLS.get();
        monitoringStatus = 200;
        var rejected = call(503, "POST", incident + "/alerts", body);
        assertThat(rejected.get("detail").asString()).isEqualTo("Alert validation is unavailable.");
        assertThat(MONITORING_CALLS.get()).isEqualTo(requests);
        call(200, "GET", incident, null);
        assertThat(events(incident)).hasSize(1);
    }
    private UUID tenant;
    private UUID user;

    @DynamicPropertySource
    static void identityProperties(DynamicPropertyRegistry properties) {
        properties.add("incident.monitoring-url", () -> "http://127.0.0.1:" + MONITORING.getAddress().getPort());
        properties.add("incident.identity.base-url", () -> "http://127.0.0.1:" + IDENTITY.getAddress().getPort());
        properties.add("incident.identity.issuer", () -> ISSUER);
        properties.add("incident.identity.audience", () -> AUDIENCE);
        properties.add("incident.identity.service-token", () -> SERVICE_CREDENTIAL);
    }

    @BeforeEach
    void initializeTenant() {
        tenant = UUID.randomUUID();
        user = UUID.randomUUID();
        VALIDATION_STATUS.set(204);
        monitoringStatus = 200;
        monitoringBody = null;
        serviceId = UUID.randomUUID();
        ELIGIBILITY.set(204);
    }

    @AfterAll
    static void closeIdentity() {
        IDENTITY.stop(0);
        MONITORING.stop(0);
        HTTP.close();
    }

    @Test
    void enforcesSignatureClaimsExpiryAndAnActiveTenant() throws Exception {
        assertThat(request("GET", INCIDENTS, null, null).statusCode()).isEqualTo(401);
        assertThat(request("GET", INCIDENTS, "invalid", null).statusCode()).isEqualTo(401);
        assertThat(request("GET", INCIDENTS, sign(key(), ISSUER, AUDIENCE, tenant, "ADMIN", false), null).statusCode()).isEqualTo(401);
        assertThat(request("GET", INCIDENTS, sign(KEY, "https://other.example.test", AUDIENCE, tenant, "ADMIN", false), null).statusCode()).isEqualTo(401);
        assertThat(request("GET", INCIDENTS, sign(KEY, ISSUER, "wrong", tenant, "ADMIN", false), null).statusCode()).isEqualTo(401);
        assertThat(request("GET", INCIDENTS, sign(KEY, ISSUER, AUDIENCE, tenant, "ADMIN", true), null).statusCode()).isEqualTo(401);
        assertThat(request("GET", INCIDENTS, sign(KEY, ISSUER, AUDIENCE, tenant, null, false), null).statusCode()).isEqualTo(401);
        assertThat(request("GET", INCIDENTS, sign(KEY, ISSUER, AUDIENCE, null, null, false), null).statusCode()).isEqualTo(403);
        assertThat(request("GET", INCIDENTS, token("VIEWER"), null).statusCode()).isEqualTo(200);
    }

    @Test
    void failsClosedOnRevokedOrStaleContextAndUnavailableValidation() throws Exception {
        var jwt = token("OWNER");
        int previous = VALIDATIONS.get();
        assertThat(request("GET", INCIDENTS, jwt, null).statusCode()).isEqualTo(200);
        VALIDATION_STATUS.set(401); // Identity uses 401 for revocation and stale membership or role.
        assertThat(request("GET", INCIDENTS, jwt, null).statusCode()).isEqualTo(401);
        assertThat(VALIDATIONS.get()).isGreaterThanOrEqualTo(previous + 2);
        for (int unavailable : List.of(403, 500, 503)) {
            VALIDATION_STATUS.set(unavailable);
            var response = request("POST", INCIDENTS, jwt, creation());
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(response.headers().firstValue("Retry-After")).contains("5");
            assertThat(response.body()).doesNotContain(SERVICE_CREDENTIAL, jwt);
        }
        assertThat(jdbc.queryForObject("select count(*) from incidents where organization_id=?", Long.class, tenant)).isZero();
    }

    private HttpResponse<String> request(String method, String path, String token, Object payload, String... headers) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(10))
                .method(method, payload == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)));
        if (payload != null) builder.header("Content-Type", "application/json");
        if (token != null) builder.header("Authorization", "Bearer " + token);
        if (headers.length > 0) builder.headers(headers);
        return HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String token(String role) throws JOSEException {
        return sign(KEY, ISSUER, AUDIENCE, tenant, role, false);
    }

    private String sign(RSAKey key, String issuer, String audience, UUID organization, String role, boolean expired)
            throws JOSEException {
        Instant now = Instant.now();
        var claims = new JWTClaimsSet.Builder().issuer(issuer).audience(audience).subject(user.toString())
                .jwtID(UUID.randomUUID().toString()).claim("sid", UUID.randomUUID().toString())
                .issueTime(Date.from(now.minusSeconds(180))).expirationTime(Date.from(now.plusSeconds(expired ? -90 : 300)));
        if (organization != null) claims.claim("org_id", organization.toString());
        if (role != null) claims.claim("role", role);
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(), claims.build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private static RSAKey key() {
        try {
            return new RSAKeyGenerator(2048).keyID("incident-test").generate();
        } catch (JOSEException failure) {
            throw new IllegalStateException("Could not create test signing key", failure);
        }
    }

    private static HttpServer identity() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/.well-known/jwks.json", exchange -> {
                try (exchange) {
                    byte[] data = new JWKSet(KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, data.length);
                    exchange.getResponseBody().write(data);
                }
            });
            server.createContext("/internal/v1/identity/sessions/validate", exchange -> {
                try (exchange) {
                    VALIDATIONS.incrementAndGet();
                    String authorization = exchange.getRequestHeaders().getFirst("Authorization");
                    boolean permitted = "POST".equals(exchange.getRequestMethod())
                            && SERVICE_CREDENTIAL.equals(exchange.getRequestHeaders().getFirst("X-OpsPilot-Service-Credential"))
                            && authorization != null && authorization.startsWith("Bearer ");
                    exchange.sendResponseHeaders(permitted ? VALIDATION_STATUS.get() : 403, -1);
                }
            });
            server.createContext("/internal/v1/identity/incident-assignees/validate", exchange -> {
                try (exchange) {
                    boolean valid = "POST".equals(exchange.getRequestMethod())
                            && SERVICE_CREDENTIAL.equals(exchange.getRequestHeaders().getFirst("X-OpsPilot-Service-Credential"))
                            && exchange.getRequestHeaders().getFirst("Authorization").startsWith("Bearer ")
                            && exchange.getRequestURI().getQuery().matches("userId=[0-9a-f-]{36}");
                    exchange.sendResponseHeaders(valid ? ELIGIBILITY.get() : 403, -1);
                }
            });
            server.start();
            return server;
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("Could not start test Identity server", failure);
        }
    }

    private Map<String, String> creation() {
        return Map.of("title", "Blocked queue", "severity", "HIGH", "description", "50% backlog");
    }

    private JsonNode call(int status, String method, String path, Object body) throws Exception {
        var response = request(method, path, token("ENGINEER"), body);
        assertThat(response.statusCode()).as("%s %s %s", method, path, response.body()).isEqualTo(status);
        return json.readTree(response.body());
    }

    private String create() throws Exception {
        return INCIDENTS + "/" + call(201, "POST", INCIDENTS, creation()).get("id").asString();
    }

    private JsonNode events(String path) throws Exception {
        return call(200, "GET", path + "/timeline", null).get("items");
    }

    @Test
    void createsManualIncidentAndRecordsAuthenticatedActor() throws Exception {
        var response = request("POST", INCIDENTS, token("OWNER"), creation());
        assertThat(response.statusCode()).isEqualTo(201);
        var incident = json.readTree(response.body());
        String path = INCIDENTS + "/" + incident.get("id").asString();
        assertThat(response.headers().firstValue("Location")).contains(path);
        assertThat(incident.get("createdBy").asString()).isEqualTo(user.toString());
        assertThat(incident.get("organizationId").asString()).isEqualTo(tenant.toString());
        assertThat(incident.get("source").asString()).isEqualTo("MANUAL");
        assertThat(incident.get("status").asString()).isEqualTo("OPEN");
        assertThat(call(200, "GET", path, null)).isEqualTo(incident);
        var history = events(path);
        assertThat(history.size()).isOne();
        assertThat(history.get(0).get("actorId").asString()).isEqualTo(user.toString());
        assertThat(history.get(0).get("eventType").asString()).isEqualTo("INCIDENT_CREATED");
    }

    @Test
    void rejectsImmutableFieldsAndInvalidContent() throws Exception {
        String path = create();
        for (String field : List.of("organizationId", "id", "source", "openedAt", "createdBy", "assignedTo", "status")) {
            call(400, "PATCH", path, Map.of(field, "forged"));
        }
        call(400, "POST", INCIDENTS, Map.of("title", " ", "severity", "LOW"));
        call(400, "PATCH", path, Map.of("title", "x".repeat(201)));
        call(400, "PATCH", path, java.util.Collections.singletonMap("severity", null));
        call(400, "PATCH", path, Map.of("severity", 1));
        call(400, "PATCH", path, Map.of("title", 123));
        call(400, "PATCH", path, Map.of("title", "  "));
        call(400, "POST", path + "/notes", Map.of("message", true));
        call(400, "POST", path + "/notes", Map.of("message", "  "));
        call(400, "POST", path + "/notes", Map.of("message", "x".repeat(2001)));
        assertThat(events(path).size()).isOne();
    }

    @Test
    void distinguishesNullableFieldsAndAvoidsNoOpEvents() throws Exception {
        String path = create();
        var body = Map.of("rootCause", "Confirmed failure", "title", "New title", "severity", "LOW");
        var updated = call(200, "PATCH", path, body);
        assertThat(updated.get("description").asString()).isEqualTo("50% backlog");
        assertThat(call(200, "PATCH", path, body)).isEqualTo(updated);
        var history = events(path);
        assertThat(history.size()).isEqualTo(3);
        assertThat(history.toString()).contains("INCIDENT_UPDATED", "SEVERITY_CHANGED");
        var cleared = call(200, "PATCH", path, java.util.Collections.singletonMap("description", null));
        assertThat(cleared.get("description").isNull()).isTrue();
        assertThat(cleared.get("rootCause").asString()).isEqualTo("Confirmed failure");
        assertThat(call(200, "PATCH", path, java.util.Collections.singletonMap("rootCause", null))
                .get("rootCause").isNull()).isTrue();
    }

    @Test
    void enforcesAllTransitionsAndTerminalResolution() throws Exception {
        var resolve = Map.of("status", "RESOLVED", "resolutionSummary", "Queue drained");
        for (var stages : List.of(List.of("INVESTIGATING", "MITIGATED"), List.of("MITIGATED"),
                List.of("INVESTIGATING"), List.<String>of())) {
            var path = create();
            var status = path + "/status";
            for (String stage : stages) {
                var body = Map.of("status", stage);
                var changed = call(200, "PATCH", status, body);
                assertThat(changed.get(stage.toLowerCase(java.util.Locale.ROOT) + "At").isNull()).isFalse();
                assertThat(call(200, "PATCH", status, body)).isEqualTo(changed);
                call(409, "PATCH", status, Map.of("status", "OPEN"));
                if (stage.equals("MITIGATED")) call(409, "PATCH", status, Map.of("status", "INVESTIGATING"));
            }
            call(400, "PATCH", status, Map.of("status", "RESOLVED"));
            call(400, "PATCH", status, Map.of("status", "RESOLVED", "resolutionSummary", " "));
            var done = call(200, "PATCH", status, resolve);
            assertThat(done.get("rootCause").isNull()).isTrue();
            assertThat(call(200, "PATCH", status, resolve)).isEqualTo(done);
            call(409, "PATCH", status, Map.of("status", "RESOLVED", "resolutionSummary", "Changed"));
            for (String invalid : List.of("OPEN", "INVESTIGATING", "MITIGATED")) {
                call(409, "PATCH", status, Map.of("status", invalid));
            }
            call(409, "PATCH", path, Map.of("severity", "LOW"));
            call(409, "PUT", path + "/assignment", Map.of("assignedTo", user));
            assertThat(events(path).size()).isEqualTo(stages.size() + 2);
            var note = call(201, "POST", path + "/notes", Map.of("message", "<plain text>"));
            assertThat(note.get("message").asString()).isEqualTo("<plain text>");
            assertThat(call(200, "GET", path, null)).isEqualTo(done);
            assertThat(events(path).toString()).contains("INCIDENT_RESOLVED", "NOTE_ADDED");
        }
    }

    @Test
    void validatesAssignmentAndExplicitUnassignment() throws Exception {
        String path = create();
        String assignment = path + "/assignment";
        var body = Map.of("assignedTo", user);
        call(400, "PUT", assignment, Map.of());
        call(400, "PUT", assignment, Map.of("assignedTo", ""));
        ELIGIBILITY.set(422);
        call(400, "PUT", assignment, body);
        ELIGIBILITY.set(500);
        call(503, "PUT", assignment, body);
        ELIGIBILITY.set(401);
        call(401, "PUT", assignment, body);
        assertThat(events(path).size()).isOne();
        ELIGIBILITY.set(204);
        var assigned = call(200, "PUT", assignment, body);
        assertThat(assigned.get("assignedTo").asString()).isEqualTo(user.toString());
        assertThat(assigned.get("status").asString()).isEqualTo("OPEN");
        assertThat(call(200, "PUT", assignment, body)).isEqualTo(assigned);
        for (int n = 0; n < 2; n++) {
            assertThat(call(200, "PUT", assignment, java.util.Collections.singletonMap("assignedTo", null))
                    .get("assignedTo").isNull()).isTrue();
        }
        assertThat(events(path).size()).isEqualTo(3);
    }

    @Test
    void combinesFiltersAndPaginatesBothResources() throws Exception {
        create();
        String path = create();
        call(200, "PUT", path + "/assignment", Map.of("assignedTo", user));
        String filter = "?status=OPEN&severity=HIGH&source=MANUAL&assignedTo=" + user
                + "&search=BACKLOG&openedFrom=2000-01-01T00:00:00Z&openedTo=2100-01-01T00:00:00Z";
        var items = call(200, "GET", INCIDENTS + filter, null).get("items");
        assertThat(items.size()).isOne();
        assertThat(path).endsWith(items.get(0).get("id").asString());
        assertThat(call(200, "GET", INCIDENTS + "?search=%25x", null).get("items").size()).isZero();
        for (String route : List.of(INCIDENTS, path + "/timeline")) {
            var first = call(200, "GET", route + "?size=1", null);
            var last = call(200, "GET", route + "?size=1&page=1", null);
            assertThat(first.get("hasNext").asBoolean()).isTrue();
            assertThat(last.get("hasNext").asBoolean()).isFalse();
            assertThat(first.get("items")).isNotEqualTo(last.get("items"));
            call(400, "GET", route + "?size=101", null);
            call(400, "GET", route + "?page=-1", null);
        }
        call(400, "GET", INCIDENTS + "?status=UNKNOWN", null);
        call(400, "GET", INCIDENTS + "?status=OPEN&status=RESOLVED", null);
        call(400, "GET", INCIDENTS + "?organizationId=" + tenant, null);
        call(400, "GET", INCIDENTS + "?openedFrom=invalid", null);
        call(400, "GET", INCIDENTS + "?openedFrom=2030-01-01T00:00:00Z&openedTo=2020-01-01T00:00:00Z", null);
    }

    @Test
    void enforcesRolesAndHidesOtherTenants() throws Exception {
        String path = create();
        for (String role : List.of("OWNER", "ADMIN", "ENGINEER", "VIEWER")) {
            var jwt = token(role);
            assertThat(request("GET", path, jwt, null).statusCode()).isEqualTo(200);
            assertThat(request("GET", path + "/timeline", jwt, null).statusCode()).isEqualTo(200);
            assertThat(request("POST", INCIDENTS, jwt, creation()).statusCode()).isEqualTo(role.equals("VIEWER") ? 403 : 201);
        }
        var viewer = token("VIEWER");
        assertThat(request("PATCH", path, viewer, creation()).statusCode()).isEqualTo(403);
        assertThat(request("PATCH", path + "/status", viewer, Map.of("status", "RESOLVED")).statusCode()).isEqualTo(403);
        assertThat(request("POST", path + "/notes", viewer, Map.of("message", "x")).statusCode()).isEqualTo(403);
        assertThat(request("PUT", path + "/assignment", viewer, Map.of("assignedTo", user)).statusCode()).isEqualTo(403);
        tenant = UUID.randomUUID();
        assertThat(call(200, "GET", INCIDENTS, null).get("items").size()).isZero();
        var unknown = call(404, "GET", INCIDENTS + "/" + UUID.randomUUID(), null);
        assertThat(call(404, "GET", path, null).get("detail")).isEqualTo(unknown.get("detail"));
        call(404, "GET", path + "/timeline", null);
        call(404, "PATCH", path, creation());
        call(404, "PUT", path + "/assignment", Map.of("assignedTo", user));
        call(404, "POST", path + "/notes", Map.of("message", "x"));
    }

    @Test
    void timelineFailureRollsBackCreationAndMutation() throws Exception {
        String path = create();
        jdbc.execute("alter table incident_timeline add constraint reject_test_actor check (actor_id <> '" + user + "') not valid");
        try {
            call(500, "POST", INCIDENTS, creation());
            call(500, "PATCH", path, Map.of("severity", "LOW"));
        } finally {
            jdbc.execute("alter table incident_timeline drop constraint reject_test_actor");
        }
        assertThat(call(200, "GET", INCIDENTS, null).get("items").size()).isOne();
        assertThat(call(200, "GET", path, null).get("severity").asString()).isEqualTo("HIGH");
        assertThat(events(path).size()).isOne();
    }

    @Test
    void serializesAssignmentAndDuplicateResolutions() throws Exception {
        String path = create();
        var jwt = token("ENGINEER");
        var resolve = Map.of("status", "RESOLVED", "resolutionSummary", "Restored");
        Callable<Integer> finish = () -> request("PATCH", path + "/status", jwt, resolve).statusCode();
        try (var pool = Executors.newFixedThreadPool(3)) {
            var one = pool.submit(finish);
            var two = pool.submit(finish);
            var assign = pool.submit(() -> request("PUT", path + "/assignment", jwt, Map.of("assignedTo", user)).statusCode());
            assertThat(one.get()).isEqualTo(200);
            assertThat(two.get()).isEqualTo(200);
            int result = assign.get();
            assertThat(result).isIn(200, 409);
            var state = call(200, "GET", path, null);
            assertThat(state.get("status").asString()).isEqualTo("RESOLVED");
            assertThat(state.get("assignedTo").isNull()).isEqualTo(result == 409);
            assertThat(events(path).size()).isEqualTo(result == 409 ? 2 : 3);
        }
    }

    @Test
    void resolutionPreservesEvidenceAndRejectsConflictingReplay() throws Exception {
        String path = create();
        var status = path + "/status";
        call(200, "PATCH", path, Map.of("rootCause", "Verified evidence"));
        call(400, "PATCH", status, Map.of("status", "MITIGATED", "resolutionSummary", "Too early"));
        var resolved = call(200, "PATCH", status, Map.of("status", "RESOLVED", "resolutionSummary", "Restored"));
        assertThat(resolved.get("rootCause").asString()).isEqualTo("Verified evidence");
        assertThat(call(200, "PATCH", status, Map.of("status", "RESOLVED"))).isEqualTo(resolved);
        call(409, "PATCH", status, Map.of("status", "RESOLVED", "rootCause", "Different"));
        assertThat(events(path).size()).isEqualTo(3);
    }

    private static HttpServer monitoring() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/v1/alerts/", exchange -> {
                try (exchange) {
                    MONITORING_CALLS.incrementAndGet();
                    forwarded = exchange.getRequestHeaders().getFirst("Authorization");
                    if (!"GET".equals(exchange.getRequestMethod()) || forwarded == null
                            || exchange.getRequestHeaders().containsKey("X-OpsPilot-Service-Credential")) {
                        exchange.sendResponseHeaders(403, -1);
                        return;
                    }
                    var alert = UUID.fromString(exchange.getRequestURI().getPath().substring("/api/v1/alerts/".length()));
                    String body = monitoringBody == null ? """
                            {"id":"%s","serviceId":"%s","status":"RESOLVED","severity":"HIGH"}
                            """.formatted(alert, serviceId) : monitoringBody;
                    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(monitoringStatus, bytes.length);
                    exchange.getResponseBody().write(bytes);
                }
            });
            server.start();
            return server;
        } catch (java.io.IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    @Test
    void linksHistoricalAlertsWithRoleChecksAndListsLocalReferences() throws Exception {
        var incident = create();
        var path = incident + "/alerts";
        for (var role : List.of("OWNER", "ADMIN", "ENGINEER")) {
            var jwt = token(role);
            var episode = UUID.randomUUID();
            serviceId = UUID.randomUUID();
            var body = Map.of("alertId", episode);
            var response = request("POST", path, jwt, body);
            assertThat(response.statusCode()).isEqualTo(201);
            assertThat(("Bearer " + jwt).equals(forwarded)).isTrue();
            var link = json.readTree(response.body());
            assertThat(link.get("alertId").asString()).isEqualTo(episode.toString());
            assertThat(link.get("serviceId").asString()).isEqualTo(serviceId.toString());
            assertThat(link.get("linkedBy").asString()).isEqualTo(user.toString());
            assertThat(link.has("severity") || link.has("status")).isFalse();
            assertThat(call(200, "POST", path, body)).isEqualTo(link);
        }
        int count = MONITORING_CALLS.get();
        monitoringStatus = 503;
        for (var role : List.of("OWNER", "ADMIN", "ENGINEER", "VIEWER")) {
            assertThat(request("GET", path, token(role), null).statusCode()).isEqualTo(200);
        }
        assertThat(request("POST", path, token("VIEWER"), Map.of("alertId", UUID.randomUUID())).statusCode()).isEqualTo(403);
        var first = call(200, "GET", path + "?size=2", null);
        var second = call(200, "GET", path + "?size=2&page=1", null);
        assertThat(first.get("items").size()).isEqualTo(2);
        assertThat(first.get("hasNext").asBoolean()).isTrue();
        assertThat(second.get("items").size()).isOne();
        assertThat(second.get("hasNext").asBoolean()).isFalse();
        call(400, "GET", path + "?size=101", null);
        assertThat(MONITORING_CALLS.get()).isEqualTo(count);
        assertThat(events(incident).size()).isEqualTo(4);
        assertThat(events(incident).get(1).get("eventType").asString()).isEqualTo("ALERT_LINKED");
    }

    @Test
    void rejectsUntrustedMetadataForeignResourcesAndUnavailableMonitoring() throws Exception {
        String incident = create();
        String path = incident + "/alerts";
        var alert = UUID.randomUUID();
        var body = Map.of("alertId", alert);
        call(400, "POST", path, Map.of("alertId", alert, "serviceId", serviceId));
        call(400, "POST", path, Map.of("alertId", alert, "organizationId", tenant));
        call(400, "POST", path, Map.of("alertId", "invalid"));
        call(400, "POST", path, Map.of());
        monitoringBody = "internal diagnostics";
        for (int status : List.of(401, 403, 404, 500, 503, 302, 200)) {
            monitoringStatus = status;
            var error = call(status == 401 ? 401 : status == 403 || status == 404 ? 404 : 503, "POST", path, body);
            assertThat(error.toString()).doesNotContain(monitoringBody);
        }
        monitoringBody = json.writeValueAsString(Map.of("id", UUID.randomUUID(), "serviceId", serviceId));
        call(503, "POST", path, body);
        monitoringBody = json.writeValueAsString(Map.of("id", alert));
        call(503, "POST", path, body);
        assertThat(events(incident).size()).isOne();
        int count = MONITORING_CALLS.get();
        tenant = UUID.randomUUID();
        call(404, "GET", path, null);
        call(404, "POST", path, body);
        assertThat(MONITORING_CALLS.get()).isEqualTo(count);
    }

    @Test
    void resolvedIncidentOnlyReturnsExistingAssociation() throws Exception {
        String incident = create();
        var path = incident + "/alerts";
        var body = Map.of("alertId", UUID.randomUUID());
        var first = call(201, "POST", path, body);
        call(200, "PATCH", incident + "/status", Map.of("status", "RESOLVED", "resolutionSummary", "Restored"));
        assertThat(call(200, "POST", path, body)).isEqualTo(first);
        call(409, "POST", path, Map.of("alertId", UUID.randomUUID()));
        assertThat(events(incident).size()).isEqualTo(3);
    }

    @Test
    void concurrentManualLinksHaveOneOwnerAndOneEvent() throws Exception {
        String first = create();
        String second = create();
        var body = Map.of("alertId", UUID.randomUUID());
        var jwt = token("ENGINEER");
        try (var pool = Executors.newFixedThreadPool(2)) {
            var one = pool.submit(() -> request("POST", first + "/alerts", jwt, body));
            var two = pool.submit(() -> request("POST", second + "/alerts", jwt, body));
            assertThat(List.of(one.get().statusCode(), two.get().statusCode())).containsExactlyInAnyOrder(201, 409);
            var conflict = one.get().statusCode() == 409 ? one.get() : two.get();
            assertThat(conflict.body()).doesNotContain(first.substring(INCIDENTS.length() + 1), second.substring(INCIDENTS.length() + 1));
        }
        assertThat(events(first).size() + events(second).size()).isEqualTo(3);
    }

    @Test
    void failedManualTimelineAppendLeavesNoLink() throws Exception {
        var path = create();
        jdbc.execute("alter table incident_timeline add constraint reject_link check (actor_id <> '" + user + "') not valid");
        try {
            call(500, "POST", path + "/alerts", Map.of("alertId", UUID.randomUUID()));
        } finally {
            jdbc.execute("alter table incident_timeline drop constraint reject_link");
        }
        assertThat(call(200, "GET", path + "/alerts", null).get("items").size()).isZero();
        assertThat(events(path).size()).isOne();
    }

    @Test
    void concurrentManualAndAutomaticAssociationLeaveNoEmptyIncident() throws Exception {
        var manual = create();
        var alert = UUID.randomUUID();
        var opening = new AlertOpening(UUID.randomUUID(), tenant, alert, serviceId, AlertOpening.Level.HIGH,
                "Queue delays", AlertOpening.Origin.HEALTH_CHECK, Instant.now());
        var jwt = token("ADMIN");
        try (var workers = Executors.newFixedThreadPool(2)) {
            var link = workers.submit(() -> request("POST", manual + "/alerts", jwt, Map.of("alertId", alert)));
            var automatic = workers.submit(() -> correlation.correlate(opening));
            var winner = automatic.get();
            boolean manualWon = manual.equals(INCIDENTS + "/" + winner);
            assertThat(link.get().statusCode()).isEqualTo(manualWon ? 201 : 409);
            assertThat(correlation.correlate(opening)).isEqualTo(winner);
            assertThat(call(200, "GET", INCIDENTS, null).get("items").size()).isEqualTo(manualWon ? 1 : 2);
            assertThat(events(INCIDENTS + "/" + winner).size()).isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(*) from incident_alerts where organization_id=?",
                    Integer.class, tenant)).isOne();
        }
    }
}
