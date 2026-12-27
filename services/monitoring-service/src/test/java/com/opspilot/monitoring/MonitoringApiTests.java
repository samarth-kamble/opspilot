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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.opspilot.monitoring.service.cache.ServiceMetadataCache;
import com.opspilot.monitoring.service.management.ServiceManagement;
import com.opspilot.monitoring.service.api.ServiceContracts.Updates;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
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
    private static volatile String validationCorrelation;

    @Test
    void sendsValidatedCorrelationToIdentityAndReplacesInvalidIds() throws Exception {
        String token = token("OWNER");
        var accepted = request("GET", SERVICES, token, null, "X-Correlation-ID", "ops-test.request");
        assertThat(accepted.statusCode()).isEqualTo(200);
        assertThat(accepted.headers().firstValue("X-Correlation-ID")).contains("ops-test.request");
        assertThat(validationCorrelation).isEqualTo("ops-test.request");

        var replaced = request("GET", SERVICES, token, null, "X-Correlation-ID", "invalid id");
        assertThat(replaced.statusCode()).isEqualTo(200);
        String id = replaced.headers().firstValue("X-Correlation-ID").orElseThrow();
        assertThat(UUID.fromString(id).toString()).isEqualTo(id);
        assertThat(validationCorrelation).isEqualTo(id);
    }
    private static final HttpServer IDENTITY = identity();
    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);
    static { REDIS.start(); }
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    @LocalServerPort private int port;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private StringRedisTemplate cacheRedis;
    @Autowired private TransactionTemplate transaction;
    @Autowired private ServiceManagement management;
    @Autowired private MeterRegistry meters;
    @Autowired private Environment environment;

    @Test
    void cacheHitsStillValidateAuthorizationAndNeverStoreMissingTenants() throws Exception {
        String bearer = token("OWNER");
        String path = create(bearer, "cached-auth");
        String key = metadataKey(tenant, path);
        double reads = databaseReads(meters);
        assertThat(request("GET", path, bearer, null).statusCode()).isEqualTo(200);
        assertThat(cacheRedis.opsForValue().get(key)).startsWith("{");
        assertThat(request("GET", path, bearer, null).statusCode()).isEqualTo(200);
        assertThat(databaseReads(meters) - reads).isEqualTo(1);
        VALIDATION_STATUS.set(401);
        assertThat(request("GET", path, bearer, null).statusCode()).isEqualTo(401);
        VALIDATION_STATUS.set(503);
        assertThat(request("GET", path, bearer, null).statusCode()).isEqualTo(503);
        assertThat(databaseReads(meters) - reads).isEqualTo(1);
        VALIDATION_STATUS.set(204);
        UUID foreign = UUID.randomUUID();
        String foreignBearer = sign(KEY, ISSUER, AUDIENCE, foreign, "OWNER", false);
        assertThat(request("GET", path, foreignBearer, null).statusCode()).isEqualTo(404);
        assertThat(cacheRedis.hasKey(metadataKey(foreign, path))).isFalse();
    }

    @Test
    void expiresAndFallsBackForMalformedValuesAndRedisOutage() throws Exception {
        String bearer = token("OWNER");
        String path = create(bearer, "expiry");
        String key = metadataKey(tenant, path);
        var initial = body(request("GET", path, bearer, null));
        assertThat(cacheRedis.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(1L, 3000L);
        long waitUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
        while (Boolean.TRUE.equals(cacheRedis.hasKey(key)) && System.nanoTime() < waitUntil) Thread.sleep(40);
        assertThat(cacheRedis.hasKey(key)).isFalse();
        double before = databaseReads(meters);
        assertThat(body(request("GET", path, bearer, null))).isEqualTo(initial);
        assertThat(databaseReads(meters) - before).isEqualTo(1);

        cacheRedis.opsForValue().set(key, "{malformed", Duration.ofSeconds(1));
        assertThat(body(request("GET", path, bearer, null))).isEqualTo(initial);
        cacheRedis.opsForValue().set(key, "x".repeat(8193), Duration.ofSeconds(1));
        assertThat(body(request("GET", path, bearer, null))).isEqualTo(initial);
        cacheRedis.opsForValue().set(key, json.writeValueAsString(initial).replace(tenant.toString(),
                UUID.randomUUID().toString()), Duration.ofSeconds(1));
        assertThat(body(request("GET", path, bearer, null))).isEqualTo(initial);

        var docker = DockerClientFactory.instance().client();
        docker.pauseContainerCmd(REDIS.getContainerId()).exec();
        try {
            var fallback = request("GET", path, bearer, null);
            assertThat(fallback.statusCode()).isEqualTo(200);
            assertThat(body(fallback)).isEqualTo(initial);
            assertThat(meters.get("monitoring.metadata.cache.outcomes")
                    .tags("outcome", "postgres", "operation", "unavailable").counter().count()).isPositive();
            assertThat(request("PATCH", path, bearer, Map.of("name", "Committed during Redis outage")).statusCode())
                    .isEqualTo(200);
            assertThat(management.details(tenant, serviceId(path)).name()).isEqualTo("Committed during Redis outage");
        } finally {
            docker.unpauseContainerCmd(REDIS.getContainerId()).exec();
        }
    }

    @Test
    void rollbackPreservesCacheButDeactivationInvalidatesAfterCommit() throws Exception {
        String bearer = token("OWNER");
        String path = create(bearer, "cached-rollback");
        String key = metadataKey(tenant, path);
        var original = body(request("GET", path, bearer, null));
        String originalCache = cacheRedis.opsForValue().get(key);
        transaction.executeWithoutResult(status -> {
            Updates updates = new Updates();
            updates.name = "Do not commit";
            management.update(tenant, serviceId(path), updates);
            status.setRollbackOnly();
        });
        assertThat(cacheRedis.opsForValue().get(key)).isEqualTo(originalCache);
        assertThat(body(request("GET", path, bearer, null))).isEqualTo(original);
        assertThat(request("DELETE", path, bearer, null).statusCode()).isEqualTo(204);
        assertThat(cacheRedis.hasKey(key)).isFalse();
        assertThat(body(request("GET", path, bearer, null)).get("active").asBoolean()).isFalse();
    }

    @Test
    void secondInstanceCannotRefillAnInvalidatedReservation() throws Exception {
        String bearer = token("OWNER");
        String path = create(bearer, "stale-fill");
        String key = metadataKey(tenant, path);
        try (var replica = replica(false); var workers = Executors.newSingleThreadExecutor()) {
            var cache = replica.getBean(ServiceMetadataCache.class);
            var authoritative = replica.getBean(ServiceManagement.class);
            var read = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var late = workers.submit(() -> cache.read(tenant, serviceId(path), () -> {
                var snapshot = authoritative.details(tenant, serviceId(path));
                read.countDown();
                try {
                    if (!release.await(8, TimeUnit.SECONDS)) throw new IllegalStateException("test deadline");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
                return snapshot;
            }));
            try {
                assertThat(read.await(8, TimeUnit.SECONDS)).isTrue();
                assertThat(cacheRedis.opsForValue().get(key)).startsWith("!");
                assertThat(request("PATCH", path, bearer, Map.of("name", "Fresh")).statusCode()).isEqualTo(200);
                assertThat(cacheRedis.hasKey(key)).isFalse();
                assertThat(body(request("GET", path, bearer, null)).get("name").asString()).isEqualTo("Fresh");
            } finally {
                release.countDown();
            }
            assertThat(late.get(8, TimeUnit.SECONDS).name()).isEqualTo("stale-fill service");
            assertThat(body(requestAt(replica.getWebServer().getPort(), "GET", path, bearer, null))
                    .get("name").asString()).isEqualTo("Fresh");
            assertThat(replica.getBean(MeterRegistry.class).get("monitoring.metadata.cache.outcomes")
                    .tags("outcome", "superseded", "operation", "write").counter().count()).isEqualTo(1);
        }
    }

    @Test
    void comparesEquivalentAuthenticatedHttpWorkloadsWithCacheDisabledAndEnabled() throws Exception {
        String bearer = token("OWNER");
        String path = create(bearer, "cache-comparison");
        try (var disabled = replica(true)) {
            var disabledMetrics = disabled.getBean(MeterRegistry.class);
            int disabledPort = disabled.getWebServer().getPort();
            // Warm JVM, sockets, JWT keys and the DB pool in both applications.
            for (int n = 0; n < 4; n++) {
                assertThat(requestAt(disabledPort, "GET", path, bearer, null).statusCode()).isEqualTo(200);
                assertThat(request("GET", path, bearer, null).statusCode()).isEqualTo(200);
            }
            cacheRedis.delete(metadataKey(tenant, path));
            var without = measure(disabledPort, bearer, path, disabledMetrics);
            assertThat(cacheRedis.hasKey(metadataKey(tenant, path))).isFalse();
            var with = measure(port, bearer, path, meters);
            assertThat(without.retrievals()).isEqualTo(48);
            assertThat(without.hits()).isZero();
            assertThat(with.retrievals()).isLessThan(without.retrievals());
            assertThat(with.hits() + with.retrievals()).isEqualTo(48);
            System.out.printf(java.util.Locale.ROOT,
                    "OP13.1 sample mode=disabled requests=48 postgres=%.0f hits=%.0f p50_ms=%.2f p95_ms=%.2f%n"
                    + "OP13.1 sample mode=enabled requests=48 postgres=%.0f hits=%.0f p50_ms=%.2f p95_ms=%.2f%n",
                    without.retrievals(), without.hits(), without.p50(), without.p95(),
                    with.retrievals(), with.hits(), with.p50(), with.p95());
        }
    }

    private record Sample(double retrievals, double hits, double p50, double p95) {}

    private Sample measure(int endpoint, String bearer, String path, MeterRegistry registry) throws Exception {
        double reads = databaseReads(registry);
        double hits = cacheHits(registry);
        try (var workers = Executors.newFixedThreadPool(4)) {
            var tasks = java.util.stream.IntStream.range(0, 48).<Callable<Long>>mapToObj(index -> () -> {
                long start = System.nanoTime();
                assertThat(requestAt(endpoint, "GET", path, bearer, null).statusCode()).isEqualTo(200);
                return System.nanoTime() - start;
            }).toList();
            var durations = new java.util.ArrayList<Long>();
            for (var future : workers.invokeAll(tasks, 30, TimeUnit.SECONDS)) durations.add(future.get());
            durations.sort(Long::compare);
            return new Sample(databaseReads(registry) - reads, cacheHits(registry) - hits,
                    durations.get(23) / 1_000_000.0, durations.get(45) / 1_000_000.0);
        }
    }

    private double databaseReads(MeterRegistry registry) {
        return registry.find("monitoring.metadata.cache.outcomes").tag("outcome", "postgres").counters().stream()
                .mapToDouble(counter -> counter.count()).sum();
    }

    private double cacheHits(MeterRegistry registry) {
        return registry.find("monitoring.metadata.cache.outcomes").tag("outcome", "hit").counters().stream()
                .mapToDouble(counter -> counter.count()).sum();
    }

    private String metadataKey(UUID organization, String path) {
        return "opspilot:monitoring:metadata:v1:" + organization + ":" + serviceId(path);
    }

    private ServletWebServerApplicationContext replica(boolean disabled) {
        var required = List.of("spring.datasource.url", "spring.datasource.username", "spring.datasource.password",
                "spring.datasource.hikari.schema", "spring.flyway.default-schema", "spring.data.redis.host",
                "spring.data.redis.port", "spring.data.redis.password", "monitoring.identity.base-url",
                "monitoring.identity.issuer", "monitoring.identity.audience", "monitoring.identity.service-token");
        var arguments = new java.util.ArrayList<>(List.of("--server.port=0", "--server.address=127.0.0.1",
                "--monitoring.metadata-cache.enabled=" + !disabled, "--monitoring.metadata-cache.ttl-ms=3000",
                "--monitoring.metadata-cache.jitter-ms=0"));
        for (String key : required) arguments.add("--" + key + "=" + environment.getRequiredProperty(key));
        return (ServletWebServerApplicationContext) new SpringApplicationBuilder(MonitoringServiceApplication.class)
                .profiles("local-dev").run(arguments.toArray(String[]::new));
    }

    @Test
    @org.springframework.test.annotation.DirtiesContext(methodMode = org.springframework.test.annotation.DirtiesContext.MethodMode.AFTER_METHOD)
    void openIdentitySessionCircuitFailsClosedWithoutReusingAuthorization() throws Exception {
        String bearer = token("OWNER");
        assertThat(request("GET", SERVICES, bearer, null).statusCode()).isEqualTo(200);
        VALIDATION_STATUS.set(503);
        for (int attempt = 0; attempt < 20; attempt++) {
            assertThat(request("GET", SERVICES, bearer, null).statusCode()).isEqualTo(503);
        }
        int calls = VALIDATIONS.get();
        VALIDATION_STATUS.set(204);
        var response = request("GET", SERVICES, bearer, null);
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).contains("Session validation is unavailable").doesNotContain(SERVICE_CREDENTIAL);
        assertThat(VALIDATIONS.get()).isEqualTo(calls);
    }
    private UUID tenant;
    private UUID user;

    @DynamicPropertySource
    static void identityProperties(DynamicPropertyRegistry properties) {
        useIsolatedSchema(properties,"monitoring_api");
        properties.add("monitoring.metadata-cache.enabled", () -> true);
        properties.add("monitoring.metadata-cache.ttl-ms", () -> 3000);
        properties.add("monitoring.metadata-cache.jitter-ms", () -> 0);
        properties.add("spring.data.redis.host", REDIS::getHost);
        properties.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        properties.add("spring.data.redis.password", () -> "");
        properties.add("monitoring.webhooks.max-pending",()->2);
        properties.add("monitoring.webhooks.max-conditions",()->2);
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

    private static final String INTEGRATIONS="/api/v1/alert-integrations";
    @Autowired private com.opspilot.monitoring.alert.processing.AlertProjection projection;

    private record Machine(UUID id,String token) {
        String path() { return INTEGRATIONS+"/"+id; }
        @Override public String toString() { return "Machine[redacted]"; }
    }

    private Machine integration(String owner,String service) throws Exception {
        var reply=request("POST",INTEGRATIONS,owner,Map.of("name","Application","type","GENERIC_WEBHOOK","serviceId",serviceId(service)));
        assertThat(reply.statusCode()).isEqualTo(201);
        var json=body(reply);
        return new Machine(UUID.fromString(json.get("integration").get("id").asString()),json.get("token").asString());
    }

    private Map<String,Object> webhook(String id,long sequence,String status) {
        return new java.util.HashMap<>(Map.of("eventId",id,"conditionKey","cpu","sequence",sequence,"status",status,
                "severity","HIGH","title","CPU threshold","occurredAt","2026-01-01T00:00:00Z"));
    }

    private HttpResponse<String> deliver(Machine machine,Map<String,Object> payload) throws Exception {
        return request("POST",machine.path()+"/events",machine.token,payload);
    }

    private void drain() {
        for (int i=0; i<200; i++) if (!projection.processOne(1000,60000)) return;
        throw new AssertionError("Pending stream did not drain");
    }

    @Test
    void integrationCredentialsAreOneTimeScopedRotatableAndRevocable() throws Exception {
        var owner=token("OWNER");
        var service=create(owner,"hooks");
        var machine=integration(owner,service);
        byte[] hash=jdbc.queryForObject("select credential_hash from alert_integrations where id=?",byte[].class,machine.id);
        assertThat(java.security.MessageDigest.isEqual(hash,java.security.MessageDigest.getInstance("SHA-256")
                .digest(machine.token.getBytes(StandardCharsets.US_ASCII)))).isTrue();
        var input=Map.of("serviceId",serviceId(service),"name","App","type","GENERIC_WEBHOOK");
        for (String role:List.of("OWNER","ADMIN","ENGINEER","VIEWER")) {
            String jwt=token(role);
            var safe=request("GET",machine.path(),jwt,null);
            assertThat(safe.statusCode()).isEqualTo(200);
            assertThat(body(safe).has("token") || body(safe).has("credentialHash")).isFalse();
            assertThat(body(request("GET",INTEGRATIONS,jwt,null)).get("items").size()).isOne();
            if(role.equals("ENGINEER") || role.equals("VIEWER")) {
                assertThat(request("POST",INTEGRATIONS,jwt,input).statusCode()).isEqualTo(403);
                assertThat(request("POST",machine.path()+"/rotate-token",jwt,null).statusCode()).isEqualTo(403);
                assertThat(request("DELETE",machine.path(),jwt,null).statusCode()).isEqualTo(403);
            }
        }
        String foreign=sign(KEY,ISSUER,AUDIENCE,UUID.randomUUID(),"OWNER",false);
        assertThat(request("POST",INTEGRATIONS,foreign,input).statusCode()).isEqualTo(404);
        assertThat(request("GET",machine.path(),foreign,null).statusCode()).isEqualTo(404);
        assertThat(request("GET",SERVICES,machine.token,null).statusCode()).isEqualTo(401);
        var payload=webhook("one",1,"FIRING");
        for(String invalid:List.of(owner,"wrong"))
            assertThat(request("POST",machine.path()+"/events",invalid,payload).statusCode()).isEqualTo(401);
        assertThat(request("POST",machine.path()+"/events",null,payload).statusCode()).isEqualTo(401);
        var rotation=request("POST",machine.path()+"/rotate-token",token("ADMIN"),null);
        assertThat(rotation.statusCode()).isEqualTo(200);
        var replacement=new Machine(machine.id,body(rotation).get("token").asString());
        assertThat(deliver(machine,payload).statusCode()).isEqualTo(401);
        assertThat(deliver(replacement,payload).statusCode()).isEqualTo(202);
        assertThat(request("DELETE",machine.path(),owner,null).statusCode()).isEqualTo(204);
        assertThat(deliver(replacement,payload).statusCode()).isEqualTo(401);
        drain();
        assertThat(jdbc.queryForList("select resolution_reason from alerts where integration_id=?",String.class,machine.id))
                .containsExactly("INTEGRATION_DISABLED");
    }

    @Test
    void normalizedRetryAndMonotonicSequencesPreserveExternalEpisodes() throws Exception {
        var owner=token("OWNER");
        var service=create(owner,"external-episodes");
        var m=integration(owner,service);
        assertThat(deliver(m,webhook("early-resolution",2,"RESOLVED")).statusCode()).isEqualTo(202);
        assertThat(body(deliver(m,webhook("late",1,"FIRING"))).get("disposition").asString()).isEqualTo("STALE");
        drain();
        assertThat(jdbc.queryForList("select id from alerts where integration_id=?",UUID.class,m.id)).isEmpty();
        var opening=webhook("opening",3,"FIRING");
        var accepted=body(deliver(m,opening));
        opening.put("title"," CPU threshold ");
        var duplicate=body(deliver(m,opening));
        assertThat(duplicate.get("deliveryId")).isEqualTo(accepted.get("deliveryId"));
        assertThat(duplicate.get("disposition").asString()).isEqualTo("DUPLICATE");
        assertThat(deliver(m,webhook("conflict",3,"FIRING")).statusCode()).isEqualTo(409);
        opening.put("description","different");
        assertThat(deliver(m,opening).statusCode()).isEqualTo(409);
        drain();
        UUID id=jdbc.queryForObject("select id from alerts where integration_id=?",UUID.class,m.id);
        assertThat(request("POST",ALERTS+"/"+id+"/acknowledge",owner,null).statusCode()).isEqualTo(200);
        var update=webhook("still-firing",5,"FIRING");
        update.put("severity","LOW");
        assertThat(deliver(m,update).statusCode()).isEqualTo(202);
        request("POST",service+"/pause",owner,null);
        drain();
        var alert=body(request("GET",ALERTS+"/"+id,owner,null));
        assertThat(alert.get("occurrenceCount").asLong()).isEqualTo(2);
        assertThat(alert.get("acknowledged").asBoolean()).isTrue();
        assertThat(alert.get("status").asString()).isEqualTo("FIRING");
        assertThat(alert.get("severity").asString()).isEqualTo("LOW");
        assertThat(deliver(m,webhook("resolved",6,"RESOLVED")).statusCode()).isEqualTo(202);
        assertThat(deliver(m,webhook("new",7,"FIRING")).statusCode()).isEqualTo(202);
        drain();
        assertThat(body(request("GET",ALERTS+"/"+id,owner,null)).get("resolutionReason").asString()).isEqualTo("EXTERNAL_RESOLVED");
        assertThat(jdbc.queryForObject("select acknowledged_at is null from alerts where integration_id=? and status='FIRING'",Boolean.class,m.id)).isTrue();
        request("DELETE",service,owner,null);
        assertThat(deliver(m,webhook("after",8,"FIRING")).statusCode()).isEqualTo(401);
        drain();
        assertThat(jdbc.queryForList("select resolution_reason from alerts where integration_id=? order by first_seen_at",String.class,m.id))
                .containsExactly("EXTERNAL_RESOLVED","SERVICE_DEACTIVATED");
    }

    @Test
    void validatesWebhookInputAndBoundsAuthenticatedTraffic() throws Exception {
        var owner=token("OWNER");
        var m=integration(owner,create(owner,"webhook-limits"));
        var bad=webhook("one",1,"FIRING");
        bad.put("organizationId",tenant.toString());
        assertThat(deliver(m,bad).statusCode()).isEqualTo(400);
        bad.remove("organizationId");
        bad.put("sequence",0);
        assertThat(deliver(m,bad).statusCode()).isEqualTo(400);
        bad.put("description","x".repeat(17000));
        assertThat(deliver(m,bad).statusCode()).isEqualTo(413);
        var valid=webhook("one",1,"FIRING");
        assertThat(deliver(m,valid).statusCode()).isEqualTo(202);
        assertThat(deliver(m,webhook("two",2,"FIRING")).statusCode()).isEqualTo(202);
        assertThat(deliver(m,valid).statusCode()).isEqualTo(202);
        var limited=deliver(m,webhook("three",3,"FIRING"));
        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();
        drain();
        var second=webhook("other",1,"FIRING");
        second.put("conditionKey","disk");
        assertThat(deliver(m,second).statusCode()).isEqualTo(202);
        second.put("conditionKey","network");
        second.put("eventId","last");
        assertThat(deliver(m,second).statusCode()).isEqualTo(429);
        jdbc.update("update alert_integrations set rate_count=100,rate_window=date_trunc('minute',now()) where id=?",m.id);
        assertThat(deliver(m,valid).statusCode()).isEqualTo(429);
    }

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
        return requestAt(port, method, path, token, payload, headers);
    }

    private HttpResponse<String> requestAt(int endpoint, String method, String path, String token, Object payload,
            String... headers) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + endpoint + path)).timeout(Duration.ofSeconds(10))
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
                    validationCorrelation = exchange.getRequestHeaders().getFirst("X-Correlation-ID");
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
