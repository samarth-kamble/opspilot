package com.opspilot.gateway;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;
import com.sun.net.httpserver.*;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.*;
import org.testcontainers.containers.GenericContainer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local-dev")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
abstract class GatewayTestSupport {
    static final String SERVICE = "synthetic-gateway-test-credential-32-characters";
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);
    static final RSAKey KEY;
    static final HttpServer IDENTITY;
    static final HttpServer MONITORING;
    static final HttpServer INCIDENT;
    static final AtomicInteger INCIDENT_REQUESTS = new AtomicInteger();
    static final String INCIDENTS = "/api/v1/incidents";
    static final String INCIDENT_PATH = INCIDENTS + "/" + UUID.randomUUID();
    static volatile MonitoringRequest incidentRequest;
    static volatile int incidentStatus;
    static final AtomicInteger VALIDATIONS = new AtomicInteger(), REQUESTS = new AtomicInteger();
    static volatile int validationStatus = 204;
    static volatile boolean slow;
    static volatile Map<String,List<String>> received = Map.of();
    static volatile String receivedQuery;
    static final AtomicInteger MONITORING_REQUESTS = new AtomicInteger();
    static final String SERVICE_PATH = "/api/v1/services/9b6f95a7-77ee-4cbf-9a55-4a8818f2aa92";
    static volatile MonitoringRequest monitoringRequest;
    static volatile boolean monitoringSlow;
    static volatile boolean monitoringDisconnect;

    record MonitoringRequest(String method, String path, String query, String body, Map<String, List<String>> headers) {}
    static {
        try {
            REDIS.start(); KEY = new RSAKeyGenerator(2048).keyID("gateway-test").generate();
            IDENTITY = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            IDENTITY.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            IDENTITY.createContext("/", exchange -> {
                try {
                    String path = exchange.getRequestURI().getPath();
                    if (path.equals("/.well-known/jwks.json")) { send(exchange, 200, "{\"keys\":[" + KEY.toPublicJWK().toJSONString() + "]}"); return; }
                    if (path.equals("/internal/v1/identity/sessions/validate")) {
                        VALIDATIONS.incrementAndGet();
                        send(exchange, SERVICE.equals(exchange.getRequestHeaders().getFirst("X-OpsPilot-Service-Credential")) ? validationStatus : 403, ""); return;
                    }
                    REQUESTS.incrementAndGet(); received = new TreeMap<>(String.CASE_INSENSITIVE_ORDER); received.putAll(exchange.getRequestHeaders()); receivedQuery = exchange.getRequestURI().getRawQuery();
                    if (slow) Thread.sleep(800);
                    if (path.endsWith("/authorize")) { exchange.getResponseHeaders().add("Location", "http://mock-provider/authorize?code_challenge=pkce&state=opaque"); exchange.getResponseHeaders().add("Set-Cookie", "binding=opaque; Path=/api/v1/auth/oauth; HttpOnly; SameSite=Lax"); send(exchange, 302, ""); }
                    else if (path.endsWith("/callback")) { exchange.getResponseHeaders().add("Location", "http://localhost:3000/oauth/callback#code=opaque"); send(exchange, 303, ""); }
                    else if (path.endsWith("/refresh") || path.endsWith("/exchange")) { exchange.getResponseHeaders().add("Set-Cookie", "refresh=opaque; Path=/api/v1/auth; HttpOnly; SameSite=Strict; Secure"); send(exchange, 200, "{}"); }
                    else if (path.endsWith("/forgot-password")) { exchange.getResponseHeaders().add("Retry-After", "17"); send(exchange, 429, "{\"status\":429,\"detail\":\"Identity limit\"}"); }
                    else { exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "http://localhost:3000"); exchange.getResponseHeaders().add("Access-Control-Allow-Credentials", "true"); send(exchange, path.endsWith("/register") ? 201 : 200, "{}"); }
                } catch (Exception ignored) { exchange.close(); }
            }); IDENTITY.start();
            MONITORING = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            MONITORING.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            MONITORING.createContext("/", GatewayTestSupport::monitoring);
            MONITORING.start();
            INCIDENT = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            INCIDENT.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            INCIDENT.createContext("/", GatewayTestSupport::incident);
            INCIDENT.start();
        } catch (Exception error) { throw new ExceptionInInitializerError(error); }
    }
    private static void monitoring(HttpExchange exchange) {
        try (exchange) {
            var headers = new TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER);
            headers.putAll(exchange.getRequestHeaders());
            var request = new MonitoringRequest(exchange.getRequestMethod(), exchange.getRequestURI().getRawPath(),
                    exchange.getRequestURI().getRawQuery(), new String(exchange.getRequestBody().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8), headers);
            monitoringRequest = request;
            MONITORING_REQUESTS.incrementAndGet();
            if (monitoringDisconnect) return;
            if (monitoringSlow) Thread.sleep(800);
            if ("POST".equals(request.method()) && "/api/v1/services".equals(request.path())) {
                exchange.getResponseHeaders().set("Location", SERVICE_PATH);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                byte[] bytes = "{\"registered\":true}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(201, bytes.length);
                exchange.getResponseBody().write(bytes);
            } else if ("DELETE".equals(request.method())) {
                send(exchange, 204, "");
            } else if (request.path().endsWith("/missing")) {
                exchange.getResponseHeaders().set("Cache-Control", "no-store");
                send(exchange, 404, "{\"status\":404,\"detail\":\"Service not found.\"}");
            } else {
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                byte[] bytes = "{\"forwarded\":true}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        } catch (java.io.IOException ignored) {
            // A timeout may close the connection before the fixture responds.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
    static void send(HttpExchange exchange, int status, String body) throws java.io.IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/problem+json");
        byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) exchange.getResponseBody().write(bytes); exchange.close();
    }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry p) {
        String upstream = "http://127.0.0.1:" + IDENTITY.getAddress().getPort();
        p.add("opspilot.gateway.identity-url", () -> upstream); p.add("opspilot.gateway.jwks-url", () -> upstream + "/.well-known/jwks.json");
        p.add("opspilot.gateway.monitoring-url", () -> "http://127.0.0.1:" + MONITORING.getAddress().getPort());
        p.add("opspilot.gateway.incident-url", () -> "http://127.0.0.1:" + INCIDENT.getAddress().getPort());
        p.add("opspilot.gateway.service-token", () -> SERVICE);
        p.add("spring.data.redis.host", REDIS::getHost); p.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        p.add("spring.data.redis.password", () -> "");
        p.add("opspilot.gateway.public-limit", () -> 4); p.add("opspilot.gateway.user-limit", () -> 4);
        p.add("opspilot.gateway.oauth-limit", () -> 2); p.add("opspilot.gateway.jwks-limit", () -> 3);
        p.add("opspilot.gateway.window-seconds", () -> 1); p.add("opspilot.gateway.body-bytes", () -> 1024);
        p.add("opspilot.gateway.header-bytes", () -> 4096);
        p.add("spring.cloud.gateway.server.webflux.httpclient.response-timeout", () -> "300ms");
    }
    @LocalServerPort int port;
    final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(3)).build();
    HttpResponse<String> request(String method, String path, String body, String... headers) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(5));
        builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (headers.length > 0) builder.headers(headers);
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
    String token(String issuer, String audience, Instant expiry, boolean claims) throws Exception {
        return token(issuer, audience, expiry, claims, null);
    }
    String token(String issuer, String audience, Instant expiry, boolean claims, String role) throws Exception {
        var builder = new JWTClaimsSet.Builder().subject(UUID.randomUUID().toString()).issuer(issuer).audience(audience)
                .issueTime(Date.from(Instant.now().minusSeconds(300))).expirationTime(Date.from(expiry));
        if (claims) builder.jwtID(UUID.randomUUID().toString()).claim("sid", UUID.randomUUID().toString());
        if (role != null) builder.claim("org_id", UUID.randomUUID().toString()).claim("role", role);
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(), builder.build());
        jwt.sign(new RSASSASigner(KEY)); return jwt.serialize();
    }
    String token() throws Exception { return token("http://localhost:8081", "opspilot-api", Instant.now().plusSeconds(900), true); }
    String tenantToken() throws Exception {
        return token("http://localhost:8081", "opspilot-api", Instant.now().plusSeconds(900), true, "OWNER");
    }

    private static void incident(HttpExchange exchange) throws java.io.IOException {
        try (exchange) {
            var headers = new TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER);
            headers.putAll(exchange.getRequestHeaders());
            var uri = exchange.getRequestURI();
            incidentRequest = new MonitoringRequest(exchange.getRequestMethod(), uri.getRawPath(), uri.getRawQuery(),
                    new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8), headers);
            INCIDENT_REQUESTS.incrementAndGet();
            int status = incidentStatus;
            if (status == -1) return;
            if (status == -2) {
                Thread.sleep(800);
                return;
            }
            if (status >= 400) {
                if (status == 503) exchange.getResponseHeaders().set("Retry-After", "5");
                if (status == 401) exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer");
                send(exchange, status, "{\"status\":" + status + ",\"detail\":\"Incident rejected.\"}");
                return;
            }
            if (status == 201 && uri.getPath().equals(INCIDENTS)) {
                exchange.getResponseHeaders().set("Location", INCIDENT_PATH);
            }
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, 2);
            exchange.getResponseBody().write(new byte[] {'{', '}'});
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
