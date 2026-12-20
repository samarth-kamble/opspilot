package com.opspilot.monitoring;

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
import com.opspilot.monitoring.support.MonitoringPostgresTest;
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
class MonitoringApiTests extends MonitoringPostgresTest {
    private static final String SERVICES = "/api/v1/services";
    private static final String ISSUER = "https://identity.example.test";
    private static final String AUDIENCE = "opspilot-api";
    private static final String SERVICE_CREDENTIAL = UUID.randomUUID().toString();
    private static final RSAKey KEY = key();
    private static final AtomicInteger VALIDATION_STATUS = new AtomicInteger(204);
    private static final AtomicInteger VALIDATIONS = new AtomicInteger();
    private static final HttpServer IDENTITY = identity();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    @LocalServerPort private int port;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    private UUID tenant;
    private UUID user;

    @DynamicPropertySource
    static void identityProperties(DynamicPropertyRegistry properties) {
        properties.add("monitoring.identity.base-url", () -> "http://127.0.0.1:" + IDENTITY.getAddress().getPort());
        properties.add("monitoring.identity.issuer", () -> ISSUER);
        properties.add("monitoring.identity.audience", () -> AUDIENCE);
        properties.add("monitoring.identity.service-token", () -> SERVICE_CREDENTIAL);
    }

    @BeforeEach
    void initializeTenant() {
        tenant = UUID.randomUUID();
        user = UUID.randomUUID();
        VALIDATION_STATUS.set(204);
    }

    @AfterAll
    static void closeIdentity() {
        IDENTITY.stop(0);
        HTTP.close();
    }

    @Test
    void enforcesSignatureClaimsExpiryAndAnActiveTenant() throws Exception {
        assertThat(request("GET", SERVICES, null, null).statusCode()).isEqualTo(401);
        assertThat(request("GET", SERVICES, "invalid", null).statusCode()).isEqualTo(401);
        assertThat(request("GET", SERVICES, sign(key(), ISSUER, AUDIENCE, tenant, "ADMIN", false), null).statusCode()).isEqualTo(401);
        assertThat(request("GET", SERVICES, sign(KEY, "https://other.example.test", AUDIENCE, tenant, "ADMIN", false), null).statusCode()).isEqualTo(401);
        assertThat(request("GET", SERVICES, sign(KEY, ISSUER, "wrong", tenant, "ADMIN", false), null).statusCode()).isEqualTo(401);
        assertThat(request("GET", SERVICES, sign(KEY, ISSUER, AUDIENCE, tenant, "ADMIN", true), null).statusCode()).isEqualTo(401);
        assertThat(request("GET", SERVICES, sign(KEY, ISSUER, AUDIENCE, tenant, null, false), null).statusCode()).isEqualTo(401);
        assertThat(request("GET", SERVICES, sign(KEY, ISSUER, AUDIENCE, null, null, false), null).statusCode()).isEqualTo(403);
        assertThat(request("GET", SERVICES, token("VIEWER"), null).statusCode()).isEqualTo(200);
    }

    @Test
    void failsClosedOnRevokedOrStaleContextAndUnavailableValidation() throws Exception {
        var jwt = token("OWNER");
        int previous = VALIDATIONS.get();
        assertThat(request("GET", SERVICES, jwt, null).statusCode()).isEqualTo(200);
        VALIDATION_STATUS.set(401); // Identity uses 401 for revocation and stale membership or role.
        assertThat(request("GET", SERVICES, jwt, null).statusCode()).isEqualTo(401);
        assertThat(VALIDATIONS.get()).isGreaterThanOrEqualTo(previous + 2);
        for (int unavailable : List.of(403, 500, 503)) {
            VALIDATION_STATUS.set(unavailable);
            var response = request("POST", SERVICES, jwt, registration("unavailable"));
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(response.headers().firstValue("Retry-After")).contains("5");
            assertThat(response.body()).doesNotContain(SERVICE_CREDENTIAL, jwt);
        }
        assertThat(jdbc.queryForObject("select count(*) from services where organization_id=?", Long.class, tenant)).isZero();
    }

    @Test
    void usesTenantAndCreatorFromTheBearerAndRespectsRoleBoundaries() throws Exception {
        var engineer = token("ENGINEER");
        var viewer = token("VIEWER");
        var owner = token("OWNER");
        var response = request("POST", SERVICES, engineer, registration(" Production-API "),
                "X-OpsPilot-Organization-Id", UUID.randomUUID().toString(), "X-OpsPilot-Role", "VIEWER");
        assertThat(response.statusCode()).isEqualTo(201);
        String path = location(response);
        assertThat(body(response).get("organizationId").asString()).isEqualTo(tenant.toString());
        assertThat(body(response).get("createdBy").asString()).isEqualTo(user.toString());
        assertThat(body(response).get("slug").asString()).isEqualTo("production-api");
        assertThat(body(request("GET", path + "/health", viewer, null)).get("status").asString()).isEqualTo("UNKNOWN");
        assertThat(request("POST", SERVICES, viewer, registration("forbidden")).statusCode()).isEqualTo(403);
        assertThat(request("PATCH", path, viewer, Map.of("name", "Forbidden")).statusCode()).isEqualTo(403);
        assertThat(request("PATCH", path, engineer, Map.of("name", "Allowed")).statusCode()).isEqualTo(200);
        assertThat(request("DELETE", path, engineer, null, "X-OpsPilot-Role", "OWNER").statusCode()).isEqualTo(403);
        var foreign = sign(KEY, ISSUER, AUDIENCE, UUID.randomUUID(), "OWNER", false);
        assertThat(request("GET", path, foreign, null, "X-OpsPilot-Organization-Id", tenant.toString()).statusCode()).isEqualTo(404);
        assertThat(request("PUT", path + "/health-check", foreign, Map.of("endpointUrl", "https://service.example.test/health")).statusCode()).isEqualTo(404);
        assertThat(request("GET", SERVICES + "/unknown/path", owner, null).statusCode()).isEqualTo(403);
        assertThat(request("GET", "/actuator/health", null, null).statusCode()).isEqualTo(200);
    }

    @Test
    void registersAtomicallyAndRejectsDuplicatesEvenWhenConcurrent() throws Exception {
        var admin = token("ADMIN");
        try (var workers = Executors.newFixedThreadPool(2)) {
            Callable<HttpResponse<String>> register = () -> request("POST", SERVICES, admin, registration("concurrent"));
            var responses = workers.invokeAll(List.of(register, register));
            assertThat(List.of(responses.getFirst().get().statusCode(), responses.getLast().get().statusCode()))
                    .containsExactlyInAnyOrder(201, 409);
        }
        assertThat(request("POST", SERVICES, admin, registration("CONCURRENT")).statusCode()).isEqualTo(409);
        assertThat(jdbc.queryForObject("select count(*) from service_health_states where organization_id=?", Long.class, tenant)).isEqualTo(1);

        jdbc.execute("alter table service_health_states add constraint test_state_creation_failure check (organization_id <> '"
                + tenant + "' or status <> 'UNKNOWN') not valid");
        try {
            assertThat(request("POST", SERVICES, admin, registration("rollback")).statusCode()).isEqualTo(500);
            assertThat(jdbc.queryForObject("select count(*) from services where organization_id=? and slug='rollback'", Long.class, tenant)).isZero();
        } finally {
            jdbc.execute("alter table service_health_states drop constraint test_state_creation_failure");
        }
        assertThat(request("POST", SERVICES, admin, Map.of("name", "  ", "slug", "valid",
                "environment", "PRODUCTION", "serviceType", "HTTP_API")).statusCode()).isEqualTo(400);
    }

    @Test
    void listsWithFiltersAndPatchesOnlyPresentMutableFields() throws Exception {
        var owner = token("OWNER");
        var first = create(owner, "first-api");
        var second = create(owner, "second-api");
        request("PATCH", second, owner, Map.of("environment", "TEST"));
        assertThat(request("POST", first + "/pause", owner, null).statusCode()).isEqualTo(200);
        var firstPage = body(request("GET", SERVICES + "?size=1", owner, null));
        var secondPage = body(request("GET", SERVICES + "?size=1&page=1", owner, null));
        assertThat(firstPage.get("hasNext").asBoolean()).isTrue();
        assertThat(secondPage.get("hasNext").asBoolean()).isFalse();
        assertThat(firstPage.get("items").get(0).get("id").asString())
                .isNotEqualTo(secondPage.get("items").get(0).get("id").asString());
        var filtered = body(request("GET", SERVICES + "?search=FIRST&environment=PRODUCTION&serviceType=HTTP_API&status=PAUSED", owner, null));
        assertThat(filtered.get("items").size()).isEqualTo(1);
        assertThat(request("GET", SERVICES + "?size=101", owner, null).statusCode()).isEqualTo(400);

        assertThat(request("PATCH", first, owner,
                Map.of("description", "A description", "baseUrl", "https://service.example.test")).statusCode()).isEqualTo(200);
        var cleared = json.createObjectNode().putNull("description").putNull("baseUrl").put("slug", "  Renamed  ");
        var updated = body(request("PATCH", first, owner, cleared));
        assertThat(updated.get("description").isNull()).isTrue();
        assertThat(updated.get("baseUrl").isNull()).isTrue();
        assertThat(updated.get("slug").asString()).isEqualTo("renamed");
        assertThat(updated.get("environment").asString()).isEqualTo("PRODUCTION");
        assertThat(request("PATCH", first, owner, json.createObjectNode().putNull("name")).statusCode()).isEqualTo(400);
        assertThat(request("PATCH", first, owner, Map.of("organizationId", UUID.randomUUID().toString())).statusCode()).isEqualTo(400);
    }

    @Test
    void validatesConfigurationAndKeepsPausedStateOnChanges() throws Exception {
        var engineer = token("ENGINEER");
        var path = create(engineer, "config");
        var config = path + "/health-check";
        assertThat(request("POST", path + "/resume", engineer, null).statusCode()).isEqualTo(409);
        assertThat(request("PUT", config, engineer, Map.of()).statusCode()).isEqualTo(400);
        for (String url : List.of("http://127.0.0.1", "http://2130706433", "https://[::1]", "http://localhost",
                "http://0x7f.0.0.1", "http://node.local", "https://user:password@example.test", "https://example.test#x",
                "https://example.test:99999", "https://example.test\\path", "https://example.test:/health")) {
            assertThat(request("PUT", config, engineer, Map.of("endpointUrl", url)).statusCode()).as(url).isEqualTo(400);
        }
        var healthy = request("PUT", config, engineer, Map.of("endpointUrl", "https://service.example.test/health"));
        assertThat(healthy.statusCode()).isEqualTo(200);
        assertThat(body(healthy).get("intervalSeconds").asInt()).isEqualTo(30);
        assertThat(request("PUT", config, engineer, Map.of("method", "POST")).statusCode()).isEqualTo(400);
        assertThat(request("PUT", config, engineer, Map.of("expectedStatusMin", 300)).statusCode()).isEqualTo(400);
        assertThat(request("PUT", config, engineer, Map.of("intervalSeconds", 10, "timeoutMs", 10000)).statusCode()).isEqualTo(400);
        assertThat(request("PUT", config, engineer, Map.of("recoveryThreshold", 11)).statusCode()).isEqualTo(400);
        assertThat(request("POST", path + "/pause", engineer, null).statusCode()).isEqualTo(200);
        seedObservations(path);
        var changed = body(request("PUT", config, engineer, Map.of("method", "HEAD", "timeoutMs", 3000)));
        assertThat(changed.get("method").asString()).isEqualTo("HEAD");
        assertThat(changed.get("timeoutMs").asInt()).isEqualTo(3000);
        assertThat(changed.get("expectedStatusMin").asInt()).isEqualTo(200);
        assertThat(changed.get("enabled").asBoolean()).isFalse();
        assertThat(changed.get("nextCheckAt").isNull()).isTrue();
        var paused = body(request("GET", path + "/health", engineer, null));
        assertThat(paused.get("consecutiveFailures").asInt()).isZero();
        assertThat(paused.get("status").asString()).isEqualTo("PAUSED");
        assertThat(paused.get("lastCheckedAt").isNull()).isTrue();
    }

    @Test
    void serializesConfigurationAndPauseAndPreservesResumeIdempotency() throws Exception {
        var engineer = token("ENGINEER");
        var path = create(engineer, "lifecycle");
        try (var workers = Executors.newFixedThreadPool(2)) {
            var responses = workers.invokeAll(List.<Callable<HttpResponse<String>>>of(
                    () -> request("PUT", path + "/health-check", engineer, Map.of("endpointUrl", "https://service.example.test/health")),
                    () -> request("POST", path + "/pause", engineer, null)));
            for (var response : responses) assertThat(response.get().statusCode()).isEqualTo(200);
        }
        var pausedConfig = body(request("GET", path + "/health-check", engineer, null));
        assertThat(pausedConfig.get("enabled").asBoolean()).isFalse();
        var firstPause = body(request("POST", path + "/pause", engineer, null));
        assertThat(firstPause.get("status").asString()).isEqualTo("PAUSED");
        assertThat(body(request("POST", path + "/pause", engineer, null)).get("statusChangedAt")).isEqualTo(firstPause.get("statusChangedAt"));
        assertThat(body(request("POST", path + "/resume", engineer, null)).get("status").asString()).isEqualTo("UNKNOWN");
        var scheduled = body(request("GET", path + "/health-check", engineer, null)).get("nextCheckAt");
        assertThat(scheduled.isNull()).isFalse();
        seedObservations(path);
        var repeated = body(request("POST", path + "/resume", engineer, null));
        assertThat(repeated.get("consecutiveFailures").asInt()).isEqualTo(2);
        assertThat(body(request("GET", path + "/health-check", engineer, null)).get("nextCheckAt")).isEqualTo(scheduled);
    }

    @Test
    void deactivatesSoftlyAndPaginatesRetainedHistoryWithoutRawDiagnostics() throws Exception {
        var admin = token("ADMIN");
        var path = create(admin, "retained");
        var configuration = body(request("PUT", path + "/health-check", admin, Map.of("endpointUrl", "https://service.example.test")));
        UUID configurationId = UUID.fromString(configuration.get("id").asString());
        jdbc.update("""
                insert into health_check_results (id, organization_id, service_id, health_check_config_id, is_success, error_message, checked_at)
                values (gen_random_uuid(), ?, ?, ?, false, 'private diagnostic', now() - interval '1 hour'),
                       (gen_random_uuid(), ?, ?, ?, true, null, now() - interval '1 minute')
                """, tenant, serviceId(path), configurationId, tenant, serviceId(path), configurationId);
        assertThat(request("DELETE", path, admin, null).statusCode()).isEqualTo(204);
        assertThat(request("DELETE", path, admin, null).statusCode()).isEqualTo(204);
        assertThat(body(request("GET", SERVICES, admin, null)).get("items").size()).isZero();
        assertThat(body(request("GET", SERVICES + "?includeInactive=true", admin, null)).get("items").size()).isEqualTo(1);
        assertThat(body(request("GET", path + "/health", admin, null)).get("status").asString()).isEqualTo("PAUSED");
        assertThat(body(request("GET", path + "/health-check", admin, null)).get("nextCheckAt").isNull()).isTrue();
        assertThat(request("POST", path + "/resume", admin, null).statusCode()).isEqualTo(409);
        var history = request("GET", path + "/health/history?size=1", admin, null);
        assertThat(body(history).get("items").get(0).get("success").asBoolean()).isTrue();
        assertThat(body(history).get("hasNext").asBoolean()).isTrue();
        var older = request("GET", path + "/health/history?size=1&page=1", admin, null);
        assertThat(body(older).get("items").get(0).get("success").asBoolean()).isFalse();
        assertThat(older.body()).doesNotContain("private diagnostic", "errorMessage");
        assertThat(request("GET", path + "/health/history?from=2026-01-01T00:00:00Z&to=2026-12-01T00:00:00Z", admin, null)
                .statusCode()).isEqualTo(400);
        assertThat(body(request("GET", path + "/health/history?from=2026-01-01T00:00:00Z&to=2026-01-02T00:00:00Z", admin, null))
                .get("items").size()).isZero();
        assertThat(request("GET", path + "/health/history", sign(KEY, ISSUER, AUDIENCE, UUID.randomUUID(), "VIEWER", false), null)
                .statusCode()).isEqualTo(404);
    }

    private static final String ALERTS = "/api/v1/alerts";

    private UUID insertAlert(UUID service) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into alerts(id,organization_id,service_id,fingerprint,source,alert_type,title,severity,status,
                    occurrence_count,first_seen_at,last_seen_at)
                values (?,?,?,?,'HEALTH_CHECK','SERVICE_UNAVAILABLE','Service unavailable','HIGH','FIRING',1,
                    '2026-12-01T00:00:00Z','2026-12-01T00:00:00Z')
                """,id,tenant,service,id.toString().replace("-","").repeat(2));
        return id;
    }

    @Test
    void filtersTenantAlertsUsingHalfOpenDatesAndStablePages() throws Exception {
        var owner = token("OWNER");
        UUID service = serviceId(create(owner,"alert-list"));
        UUID first = insertAlert(service);
        UUID second = insertAlert(service);
        var before = first.toString().compareTo(second.toString()) < 0 ? first : second;
        String query = ALERTS+"?status=FIRING&severity=HIGH&serviceId="+service
                +"&source=HEALTH_CHECK&acknowledged=false&from=2026-12-01T00:00:00Z&to=2026-12-02T00:00:00Z&size=1&sort=firstSeenAt,asc";
        var page = body(request("GET",query,owner,null));
        assertThat(page.get("items").get(0).get("id").asString()).isEqualTo(before.toString());
        assertThat(page.get("items").get(0).get("serviceName").asString()).isEqualTo("alert-list service");
        assertThat(page.get("hasNext").asBoolean()).isTrue();
        assertThat(body(request("GET",query+"&page=1",owner,null)).get("hasNext").asBoolean()).isFalse();
        for (String filter : List.of("severity=LOW","status=RESOLVED","acknowledged=true","serviceId="+UUID.randomUUID(),
                "to=2026-12-01T00:00:00Z","from=2026-12-01T00:00:00.000000001Z")) {
            assertThat(body(request("GET",ALERTS+"?"+filter,owner,null)).get("items").size()).isZero();
        }
        for (String invalid : List.of("page=-1","size=101","sort=title,asc","from=yesterday","severity=BAD","status=BAD",
                "serviceId=bad","acknowledged=maybe","from=2026-12-02T00:00:00Z&to=2026-12-01T00:00:00Z"))
            assertThat(request("GET",ALERTS+"?"+invalid,owner,null).statusCode()).as(invalid).isEqualTo(400);
    }

    @Test
    void protectsAlertReadsAndMutationsAndRetainsHistoricalAccess() throws Exception {
        var owner = token("OWNER");
        var service = create(owner,"alert-rbac");
        String path = ALERTS+"/"+insertAlert(serviceId(service));
        assertThat(request("GET",ALERTS,null,null).statusCode()).isEqualTo(401);
        for (String role : List.of("OWNER","ADMIN","ENGINEER","VIEWER")) {
            String jwt = token(role);
            assertThat(request("GET",ALERTS,jwt,null).statusCode()).isEqualTo(200);
            var detail = body(request("GET",path,jwt,null));
            assertThat(detail.get("status").asString()).isEqualTo("FIRING");
            assertThat(detail.get("opening").isNull()).isTrue();
            assertThat(body(request("GET",path+"/occurrences",jwt,null)).get("items").size()).isZero();
            int expected = role.equals("VIEWER") ? 403 : 200;
            for (String action : List.of("acknowledge","unacknowledge","unacknowledge"))
                assertThat(request("POST",path+"/"+action,jwt,null).statusCode()).isEqualTo(expected);
        }
        var foreign = sign(KEY,ISSUER,AUDIENCE,UUID.randomUUID(),"OWNER",false);
        assertThat(body(request("GET",ALERTS,foreign,null)).get("items").size()).isZero();
        for (String suffix : List.of("","/occurrences","/acknowledge","/unacknowledge")) {
            String method = suffix.contains("acknowledge") ? "POST" : "GET";
            assertThat(request(method,path+suffix,foreign,null).statusCode()).isEqualTo(404);
            assertThat(request(method,ALERTS+"/"+UUID.randomUUID()+suffix,owner,null).statusCode()).isEqualTo(404);
        }
        assertThat(request("DELETE",service,owner,null).statusCode()).isEqualTo(204);
        assertThat(request("GET",path,owner,null).statusCode()).isEqualTo(200);
        VALIDATION_STATUS.set(503);
        assertThat(request("GET",path,owner,null).statusCode()).isEqualTo(503);
    }

    @Test
    void concurrentActorsPreserveFirstAcknowledgementAndNoOpTimestamps() throws Exception {
        var owner = token("OWNER");
        UUID firstUser = user;
        user = UUID.randomUUID();
        var engineer = token("ENGINEER");
        String path = ALERTS+"/"+insertAlert(serviceId(create(owner,"ack-race")));
        try (var workers = Executors.newFixedThreadPool(2)) {
            var replies = workers.invokeAll(List.<Callable<HttpResponse<String>>>of(
                    () -> request("POST",path+"/acknowledge",owner,null),
                    () -> request("POST",path+"/acknowledge",engineer,null)));
            var left = body(replies.getFirst().get());
            var right = body(replies.getLast().get());
            assertThat(left.get("acknowledgedBy").asString()).isIn(firstUser.toString(),user.toString());
            assertThat(left).isEqualTo(right);
            var cleared = body(request("POST",path+"/unacknowledge",owner,null));
            assertThat(cleared.get("acknowledged").asBoolean()).isFalse();
            assertThat(cleared.get("acknowledgedBy").isNull()).isTrue();
            assertThat(body(request("POST",path+"/unacknowledge",engineer,null))).isEqualTo(cleared);
        }
    }

    private void seedObservations(String path) {
        jdbc.update("update service_health_states set consecutive_failures=2, last_checked_at=now() where service_id=?",
                serviceId(path));
    }

    private UUID serviceId(String path) { return UUID.fromString(path.substring(path.lastIndexOf('/') + 1)); }

    private String create(String token, String slug) throws Exception {
        var response = request("POST", SERVICES, token, registration(slug));
        assertThat(response.statusCode()).isEqualTo(201);
        return location(response);
    }

    private String location(HttpResponse<String> response) {
        return response.headers().firstValue("Location").orElseThrow();
    }

    private Map<String, String> registration(String slug) {
        return Map.of("name", slug.strip() + " service", "slug", slug, "environment", "PRODUCTION", "serviceType", "HTTP_API");
    }

    private JsonNode body(HttpResponse<String> response) { return json.readTree(response.body()); }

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
            return new RSAKeyGenerator(2048).keyID("monitoring-test").generate();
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
            server.start();
            return server;
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("Could not start test Identity server", failure);
        }
    }
}
