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
    private static final HttpServer IDENTITY = identity();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    @LocalServerPort private int port;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    private UUID tenant;
    private UUID user;

    @DynamicPropertySource
    static void identityProperties(DynamicPropertyRegistry properties) {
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
        ELIGIBILITY.set(204);
    }

    @AfterAll
    static void closeIdentity() {
        IDENTITY.stop(0);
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
}
