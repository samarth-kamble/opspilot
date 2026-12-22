package com.opspilot.gateway;

import com.opspilot.gateway.security.*;
import com.opspilot.gateway.config.GatewayProperties;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import reactor.core.publisher.Flux;

class GatewayIntegrationTests extends GatewayTestSupport {
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean ReactiveStringRedisTemplate redis;
    @Autowired GatewayRateLimiter limiter;
    @Autowired GatewayProperties properties;
    @BeforeEach void reset() {
        redis.getConnectionFactory().getReactiveConnection().serverCommands().flushDb().block();
        validationStatus = 204; slow = false; VALIDATIONS.set(0); REQUESTS.set(0);
        MONITORING_REQUESTS.set(0); monitoringSlow = false; monitoringDisconnect = false;
        INCIDENT_REQUESTS.set(0); incidentStatus = 200;
    }
    @Test void publicRoutingPreservesQueryAndCorrelationAndRemovesSpoofedHeaders() throws Exception {
        var response = request("POST", "/api/v1/auth/register?trace=a%2Bb", "{}", "Content-Type", "application/json", "X-Correlation-ID", "test-correlation",
                "X-User-ID", "forged", "X-Role", "OWNER", "X-Forwarded-For", "8.8.8.8", "X-OpsPilot-Service-Credential", "forged", "X-OpsPilot-Client-IP", "8.8.8.8");
        assertThat(response.statusCode()).isEqualTo(201); assertThat(receivedQuery).isEqualTo("trace=a%2Bb");
        assertThat(response.headers().firstValue("X-Correlation-ID")).contains("test-correlation");
        assertThat(received).doesNotContainKeys("X-User-ID", "X-Role", "X-Forwarded-For");
        assertThat(received.get("X-OpsPilot-Service-Credential")).containsExactly(SERVICE);
        assertThat(received.get("X-OpsPilot-Client-IP")).doesNotContain("8.8.8.8");
    }
    @Test void protectedRequestsValidateJwtAndSessionOnEveryRequest() throws Exception {
        String jwt = token();
        for (int i = 0; i < 2; i++) assertThat(request("GET", "/api/v1/organizations", null, "Authorization", "Bearer " + jwt).statusCode()).isEqualTo(200);
        assertThat(VALIDATIONS.get()).isEqualTo(2); assertThat(received.get("Authorization")).containsExactly("Bearer " + jwt);
    }
    @Test void missingMalformedAndInvalidSignatureTokensAreUnauthorized() throws Exception {
        assertThat(request("GET", "/api/v1/auth/sessions", null).statusCode()).isEqualTo(401);
        assertThat(request("GET", "/api/v1/auth/sessions", null, "Authorization", "Bearer malformed").statusCode()).isEqualTo(401);
        String jwt = token(); String[] parts = jwt.split("\\."); parts[2] = (parts[2].startsWith("A") ? "B" : "A") + parts[2].substring(1);
        assertThat(request("GET", "/api/v1/auth/sessions", null, "Authorization", "Bearer " + String.join(".", parts)).statusCode()).isEqualTo(401);
        assertThat(VALIDATIONS.get()).isZero();
    }
    @Test void issuerAudienceExpiryAndRequiredClaimsAreValidated() throws Exception {
        for (String jwt : List.of(token("wrong", "opspilot-api", Instant.now().plusSeconds(900), true),
                token("http://localhost:8081", "wrong", Instant.now().plusSeconds(900), true),
                token("http://localhost:8081", "opspilot-api", Instant.now().minusSeconds(100), true),
                token("http://localhost:8081", "opspilot-api", Instant.now().plusSeconds(900), false)))
            assertThat(request("GET", "/api/v1/auth/sessions", null, "Authorization", "Bearer " + jwt).statusCode()).isEqualTo(401);
        assertThat(VALIDATIONS.get()).isZero();
    }
    @Test void revokedOrStaleSessionsFailClosed() throws Exception {
        validationStatus = 401;
        assertThat(request("GET", "/api/v1/organizations", null, "Authorization", "Bearer " + token()).statusCode()).isEqualTo(401);
        assertThat(REQUESTS.get()).isZero();
    }
    @Test void unavailableOrUnauthenticatedInternalServiceFailsClosed() throws Exception {
        for (int status : List.of(503, 403)) {
            validationStatus = status;
            var response = request("GET", "/api/v1/organizations", null, "Authorization", "Bearer " + token());
            assertThat(response.statusCode()).isEqualTo(503); assertThat(response.headers().firstValue("Retry-After")).contains("5");
        }
        assertThat(REQUESTS.get()).isZero();
    }
    @Test void unknownInternalAndSensitiveActuatorRoutesAreDenied() throws Exception {
        for (String path : List.of("/internal/v1/identity/sessions/validate", "/actuator/env", "/actuator/gateway/routes", "/api/v1/unknown"))
            assertThat(request("GET", path, null).statusCode()).isEqualTo(403);
        assertThat(request("POST", "/internal/v1/identity/sessions/validate", "{}").statusCode()).isEqualTo(403);
        assertThat(REQUESTS.get()).isZero();
    }
    @Test void corsAndPreflightAreExplicitAndResponsesHaveNoDuplicateCors() throws Exception {
        var response = request("OPTIONS", "/api/v1/organizations", null, "Origin", "http://localhost:3000", "Access-Control-Request-Method", "GET", "Access-Control-Request-Headers", "authorization,x-correlation-id");
        assertThat(response.statusCode()).isEqualTo(200); assertThat(response.headers().firstValue("Access-Control-Allow-Credentials")).contains("true");
        response = request("POST", "/api/v1/auth/register", "{}", "Origin", "http://localhost:3000");
        assertThat(response.headers().allValues("Access-Control-Allow-Origin")).containsExactly("http://localhost:3000");
        assertThat(request("POST", "/api/v1/auth/register", "{}", "Origin", "https://evil.test").statusCode()).isEqualTo(403);
        assertThat(request("OPTIONS", "/api/v1/organizations", null, "Origin", "http://localhost:3000", "Access-Control-Request-Method", "GET", "Access-Control-Request-Headers", "x-role").statusCode()).isEqualTo(403);
    }
    @Test void cookieRequestsRequireOriginAndCsrfAndIgnoreStaleBearer() throws Exception {
        assertThat(request("POST", "/api/v1/auth/refresh", "{}", "Content-Type", "application/json").statusCode()).isEqualTo(403);
        var response = request("POST", "/api/v1/auth/refresh", "{}", "Content-Type", "application/json", "Origin", "http://localhost:3000", "X-OpsPilot-CSRF", "1", "Authorization", "Bearer malformed", "Cookie", "refresh=previous");
        assertThat(response.statusCode()).isEqualTo(200); assertThat(received).doesNotContainKey("Authorization");
        assertThat(received.get("Cookie")).containsExactly("refresh=previous");
        assertThat(response.headers().firstValue("Set-Cookie").orElseThrow()).contains("HttpOnly", "Secure", "SameSite=Strict");
    }
    @Test void oauthRedirectBindingCookieCallbackAndExchangeArePreserved() throws Exception {
        for (String provider : List.of("google", "github")) {
            var response = request("GET", "/api/v1/auth/oauth/" + provider + "/authorize", null);
            assertThat(response.statusCode()).isEqualTo(302); assertThat(response.headers().firstValue("Location").orElseThrow()).contains("code_challenge=pkce");
            assertThat(response.headers().firstValue("Set-Cookie").orElseThrow()).contains("HttpOnly", "SameSite=Lax");
            response = request("GET", "/api/v1/auth/oauth/" + provider + "/callback?state=opaque&code=provider-code", null);
            assertThat(response.statusCode()).isEqualTo(303); assertThat(response.headers().firstValue("Location").orElseThrow()).contains("#code=opaque");
        }
        assertThat(request("POST", "/api/v1/auth/oauth/exchange", "{}", "Origin", "http://localhost:3000", "Content-Type", "application/json", "X-OpsPilot-CSRF", "1").statusCode()).isEqualTo(200);
    }
    @Test void bodiesHeadersAndCorrelationAreBounded() throws Exception {
        assertThat(request("POST", "/api/v1/auth/register", "x".repeat(1025)).statusCode()).isEqualTo(413);
        assertThat(request("POST", "/api/v1/auth/register", "{}", "X-Large", "x".repeat(4500)).statusCode()).isEqualTo(431);
        var response = request("GET", "/actuator/health", null, "X-Correlation-ID", "bad id");
        assertThat(response.statusCode()).isEqualTo(400); assertThat(response.headers().firstValue("Content-Type").orElseThrow()).contains("application/problem+json");
        assertThat(response.body()).contains("correlationId");
    }
    @Test void publicJwksOauthAndUserLimitsReturnRetryAfter() throws Exception {
        for (int i = 0; i < 4; i++) assertThat(request("POST", "/api/v1/auth/login", "{}").statusCode()).isEqualTo(200);
        var response = request("POST", "/api/v1/auth/login", "{}");
        assertThat(response.statusCode()).isEqualTo(429); assertThat(response.headers().firstValue("Retry-After")).isPresent();
        for (int i = 0; i < 3; i++) assertThat(request("GET", "/.well-known/jwks.json", null).statusCode()).isEqualTo(200);
        assertThat(request("GET", "/.well-known/jwks.json", null).statusCode()).isEqualTo(429);
        String jwt = token(); for (int i = 0; i < 4; i++) assertThat(request("GET", "/api/v1/auth/sessions", null, "Authorization", "Bearer " + jwt).statusCode()).isEqualTo(200);
        assertThat(request("GET", "/api/v1/auth/sessions", null, "Authorization", "Bearer " + jwt).statusCode()).isEqualTo(429);
        for (int i = 0; i < 2; i++) assertThat(request("GET", "/api/v1/auth/oauth/google/authorize", null).statusCode()).isEqualTo(302);
        assertThat(request("GET", "/api/v1/auth/oauth/google/authorize", null).statusCode()).isEqualTo(429);
    }
    @Test void distributedCountersAreAtomicAcrossLimiterInstancesAndExpire() throws Exception {
        var other = new GatewayRateLimiter(redis, properties); AtomicInteger accepted = new AtomicInteger();
        String key = UUID.randomUUID().toString();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 20; i++) { var selected = i % 2 == 0 ? limiter : other;
                futures.add(executor.submit(() -> { try { selected.check("concurrency", key, 4).block(); accepted.incrementAndGet(); }
                    catch (RuntimeException error) { assertThat(error).isInstanceOf(GatewayFailure.class); } })); }
            for (var future : futures) future.get();
        }
        assertThat(accepted.get()).isEqualTo(4); Thread.sleep(1100); limiter.check("concurrency", key, 4).block();
    }
    @Test void redisFailureIsUnavailableRatherThanBypassed() {
        var broken = mock(ReactiveStringRedisTemplate.class);
        when(broken.execute(any(RedisScript.class), anyList(), anyList())).thenReturn(Flux.error(new IllegalStateException("offline")));
        assertThatThrownBy(() -> new GatewayRateLimiter(broken, properties).check("public", "127.0.0.1", 4).block())
                .isInstanceOf(GatewayFailure.class).satisfies(error -> assertThat(error.getMessage()).isEqualTo("Gateway rate limiting is unavailable."));
    }
    @Test void redisOutageReturnsHttp503WithoutForwarding() throws Exception {
        doReturn(Flux.error(new IllegalStateException("offline"))).when(redis).execute(any(RedisScript.class), anyList(), anyList());
        var response = request("POST", "/api/v1/auth/login", "{}");
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.headers().firstValue("Retry-After")).contains("5");
        assertThat(REQUESTS.get()).isZero();
        var webhook = request("POST", "/api/v1/alert-integrations/"+UUID.randomUUID()+"/events", "{}",
                "Authorization", "Bearer "+"a".repeat(43), "Content-Type", "application/json");
        assertThat(webhook.statusCode()).isEqualTo(503);
        assertThat(MONITORING_REQUESTS.get()).isZero();
    }
    @Test void downstreamErrorsAndRetryAfterAreNotRewritten() throws Exception {
        var response = request("POST", "/api/v1/auth/forgot-password", "{}");
        assertThat(response.statusCode()).isEqualTo(429); assertThat(response.headers().firstValue("Retry-After")).contains("17");
        assertThat(response.body()).isEqualTo("{\"status\":429,\"detail\":\"Identity limit\"}");
    }
    @Test void responseTimeoutDoesNotRetryNonIdempotentRequest() throws Exception {
        slow = true;
        var response = request("POST", "/api/v1/auth/register", "{}");
        assertThat(response.statusCode()).isEqualTo(504); assertThat(response.body()).contains("status"); assertThat(REQUESTS.get()).isEqualTo(1);
    }
    @Test void explicitContractAllowlistHasThirtyNineContracts() {
        assertThat(new GatewayRoutes().all()).filteredOn(route -> route.target() == GatewayRoutes.Target.IDENTITY
                || route.target() == GatewayRoutes.Target.LOCAL)
                .hasSize(39);
    }

    @Test void forwardsExactlyElevenMonitoringContractsAndPreservesTheirHttpSemantics() throws Exception {
        record Contract(String method, String target, String body, int status) {}
        String collection = "/api/v1/services", item = SERVICE_PATH;
        var contracts = List.of(new Contract("POST", collection, "{\"name\":\"Payment\"}", 201),
                new Contract("GET", collection + "?page=1&size=20&search=a%2Bb", null, 200),
                new Contract("GET", item, null, 200), new Contract("PATCH", item, "{\"description\":null}", 200),
                new Contract("DELETE", item, null, 204),
                new Contract("PUT", item + "/health-check", "{\"timeoutMs\":1000}", 200),
                new Contract("GET", item + "/health-check", null, 200),
                new Contract("POST", item + "/pause", null, 200),
                new Contract("POST", item + "/resume", null, 200),
                new Contract("GET", item + "/health", null, 200),
                new Contract("GET", item + "/health/history?page=2&size=10", null, 200));
        for (var contract : contracts) {
            var reply = request(contract.method(), contract.target(), contract.body(), "Authorization", "Bearer " + tenantToken(),
                    "Content-Type", "application/json", "X-Correlation-ID", "monitoring-contract");
            assertThat(reply.statusCode()).isEqualTo(contract.status());
            var target = java.net.URI.create(contract.target());
            assertThat(monitoringRequest).extracting(MonitoringRequest::method, MonitoringRequest::path, MonitoringRequest::query,
                    MonitoringRequest::body).containsExactly(contract.method(), target.getRawPath(), target.getRawQuery(),
                    contract.body() == null ? "" : contract.body());
            assertThat(reply.headers().firstValue("X-Correlation-ID")).contains("monitoring-contract");
            if (contract.status() == 201) {
                assertThat(reply.headers().firstValue("Location")).contains(item);
                assertThat(reply.body()).isEqualTo("{\"registered\":true}");
            } else if (contract.status() == 200) {
                assertThat(reply.headers().firstValue("Content-Type")).contains("application/json");
                assertThat(reply.body()).isEqualTo("{\"forwarded\":true}");
            }
        }
        assertThat(MONITORING_REQUESTS.get()).isEqualTo(11);
        assertThat(VALIDATIONS.get()).isEqualTo(11);
        assertThat(REQUESTS.get()).isZero();
        assertThat(new GatewayRoutes().all()).filteredOn(route -> route.target() == GatewayRoutes.Target.MONITORING)
                .hasSize(22);
    }

    @Test void alertContractsReachMonitoringWithTheirOwnAuthentication() throws Exception {
        String alerts="/api/v1/alerts", integrations="/api/v1/alert-integrations";
        String id="/"+java.util.UUID.randomUUID();
        for(String contract : java.util.List.of("GET "+alerts+"?size=2","GET "+alerts+id,
                "GET "+alerts+id+"/occurrences","POST "+alerts+id+"/acknowledge","POST "+alerts+id+"/unacknowledge",
                "POST "+integrations,"GET "+integrations,"GET "+integrations+id,"POST "+integrations+id+"/rotate-token",
                "DELETE "+integrations+id)) {
            String[] parts=contract.split(" ");
            var reply=request(parts[0],parts[1],null,"Authorization","Bearer "+tenantToken());
            assertThat(reply.statusCode()).isBetween(200,299);
            if (parts[0].equals("POST") && parts[1].startsWith(integrations))
                assertThat(reply.headers().firstValue("Cache-Control")).contains("no-store");
            assertThat(monitoringRequest.method()).isEqualTo(parts[0]);
            assertThat(monitoringRequest.path()).isEqualTo(java.net.URI.create(parts[1]).getPath());
        }
        String path=integrations+id+"/events", credential="Bearer "+"A".repeat(43);
        var reply=request("POST",path,"{}","Authorization",credential,"Content-Type","application/json","X-User-Id","untrusted");
        assertThat(reply.statusCode()).isEqualTo(200);
        assertThat(monitoringRequest.body()).isEqualTo("{}");
        assertThat(monitoringRequest.headers().get("Authorization")).containsExactly(credential);
        assertThat(monitoringRequest.headers()).doesNotContainKey("X-User-Id");
        assertThat(VALIDATIONS.get()).isEqualTo(10);
        assertThat(request("POST",path,"{}","Authorization","Bearer "+tenantToken()).statusCode()).isEqualTo(401);
        assertThat(request("GET",alerts,null,"Authorization",credential).statusCode()).isEqualTo(401);
        assertThat(request("POST",path+"/extra","{}").statusCode()).isEqualTo(403);
        assertThat(request("POST",path,"{}","Authorization",credential,"Content-Type","text/plain").statusCode()).isEqualTo(415);
    }

    @Test void webhookQuotasReturnRetryAfterBeforeForwarding() throws Exception {
        String path="/api/v1/alert-integrations/"+UUID.randomUUID()+"/events";
        for(String bucket:List.of("webhook-global","webhook-client")) {
            String identity=bucket.equals("webhook-global")?"all":"127.0.0.1";
            String digest=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            String key="opspilot:gateway:"+bucket+":"+digest;
            redis.opsForValue().set(key,"99999",java.time.Duration.ofSeconds(60)).block();
            var denied=request("POST",path,"{}","Authorization","Bearer "+"b".repeat(43),"Content-Type","application/json",
                    "X-Forwarded-For","192.0.2.10");
            assertThat(denied.statusCode()).isEqualTo(429);
            assertThat(denied.headers().firstValue("Retry-After")).isPresent();
            redis.delete(key).block();
        }
        assertThat(MONITORING_REQUESTS.get()).isZero();
    }

    @Test void webhookChecksStreamingBodyAndCanonicalPathBeforeForwarding() throws Exception {
        String path="/api/v1/alert-integrations/"+UUID.randomUUID()+"/events";
        String token="Bearer "+"a".repeat(43);
        var oversized=java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://localhost:"+port+path))
                .header("Authorization",token).header("Content-Type","application/json")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofInputStream(() ->
                        new java.io.ByteArrayInputStream(new byte[properties.bodyBytes()+1]))).build();
        assertThat(client.send(oversized,java.net.http.HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(413);
        assertThat(request("POST",path,"{}","Authorization",token,"Content-Encoding","gzip","Content-Type","application/json").statusCode()).isEqualTo(415);
        assertThat(request("POST",path.replace("/events","/%65vents"),"{}").statusCode()).isEqualTo(403);
        assertThat(request("GET",path,null).statusCode()).isEqualTo(403);
        assertThat(request("POST",path,"{}").statusCode()).isEqualTo(401);
        assertThat(MONITORING_REQUESTS.get()).isZero();
        assertThat(VALIDATIONS.get()).isZero();
    }

    @Test void requiresAValidBearerLiveSessionAndSelectedWorkspaceForMonitoring() throws Exception {
        String valid = tenantToken();
        String[] parts = valid.split("\\.");
        parts[2] = (parts[2].startsWith("A") ? "B" : "A") + parts[2].substring(1);
        assertThat(request("GET", SERVICE_PATH, null).statusCode()).isEqualTo(401);
        for (String invalid : List.of(String.join(".", parts),
                token("http://localhost:8081", "opspilot-api", Instant.now().minusSeconds(120), true, "OWNER"),
                token("https://wrong.example.test", "opspilot-api", Instant.now().plusSeconds(900), true, "OWNER"),
                token("http://localhost:8081", "wrong", Instant.now().plusSeconds(900), true, "OWNER"))) {
            assertThat(request("GET", SERVICE_PATH, null, "Authorization", "Bearer " + invalid).statusCode()).isEqualTo(401);
        }
        assertThat(VALIDATIONS.get()).isZero();
        assertThat(request("GET", SERVICE_PATH, null, "Authorization", "Bearer " + token(),
                "X-Organization-ID", UUID.randomUUID().toString()).statusCode()).isEqualTo(403);
        validationStatus = 401;
        assertThat(request("GET", SERVICE_PATH, null, "Authorization", "Bearer " + valid).statusCode()).isEqualTo(401);
        validationStatus = 503;
        var unavailable = request("GET", SERVICE_PATH, null, "Authorization", "Bearer " + valid);
        assertThat(unavailable.statusCode()).isEqualTo(503);
        assertThat(unavailable.headers().firstValue("Retry-After")).contains("5");
        assertThat(MONITORING_REQUESTS.get()).isZero();
    }

    @Test void monitoringReceivesTheBearerWithoutCookiesOrTrustedIdentityMetadata() throws Exception {
        String token = tenantToken();
        var reply = request("GET", "/api/v1/services/missing", null, "Authorization", "Bearer " + token,
                "Cookie", "refresh=ignored", "X-OpsPilot-CSRF", "1", "X-OpsPilot-Service-Credential", "forged",
                "X-Forwarded-For", "8.8.8.8", "X-OpsPilot-Client-IP", "8.8.8.8", "X-Role", "OWNER",
                "X-Organization-ID", UUID.randomUUID().toString(), "X-Internal-Tenant", "forged");
        assertThat(reply.statusCode()).isEqualTo(404);
        assertThat(reply.headers().firstValue("Content-Type")).contains("application/problem+json");
        assertThat(reply.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(reply.body()).isEqualTo("{\"status\":404,\"detail\":\"Service not found.\"}");
        assertThat(monitoringRequest.headers()).doesNotContainKeys("Cookie", "X-OpsPilot-CSRF",
                "X-OpsPilot-Service-Credential", "X-Forwarded-For", "X-OpsPilot-Client-IP", "X-Role",
                "X-Organization-ID", "X-Internal-Tenant");
        assertThat(monitoringRequest.headers().get("Authorization")).containsExactly("Bearer " + token);
    }

    @Test void monitoringPreflightAndIngressLimitsUseTheExistingSecurityBoundary() throws Exception {
        var preflight = request("OPTIONS", SERVICE_PATH + "/health-check", null, "Origin", "http://localhost:3000",
                "Access-Control-Request-Method", "PUT", "Access-Control-Request-Headers", "authorization,content-type");
        assertThat(preflight.statusCode()).isEqualTo(200);
        assertThat(preflight.headers().firstValue("Access-Control-Allow-Methods").orElseThrow()).contains("PUT");
        assertThat(request("PUT", SERVICE_PATH + "/health-check", "{}", "Origin", "http://localhost:3000")
                .statusCode()).isEqualTo(401);
        assertThat(request("GET", SERVICE_PATH, null, "Origin", "https://other.example.test").statusCode()).isEqualTo(403);
        assertThat(request("POST", "/api/v1/services", "x".repeat(1025)).statusCode()).isEqualTo(413);
        assertThat(request("GET", SERVICE_PATH, null, "X-Large", "x".repeat(4500)).statusCode()).isEqualTo(431);
        for (String path : List.of(SERVICE_PATH + "/private", "/control/services", "/services/payment/health",
                "/internal/v1/identity/sessions/validate", "/actuator/metrics")) {
            assertThat(request("GET", path, null).statusCode()).isEqualTo(403);
        }
        assertThat(request("PUT", SERVICE_PATH, "{}", "Authorization", "Bearer " + tenantToken()).statusCode()).isEqualTo(403);
        for (String path : List.of("/api/v1/services/%2e%2e", "/api/v1/services/%2f", "/api/v1/services/.",
                SERVICE_PATH + "%3bparam=1")) assertThat(request("GET", path, null).statusCode()).isEqualTo(400);
        assertThat(MONITORING_REQUESTS.get()).isZero();
        var created = request("POST", "/api/v1/services", "{}", "Origin", "http://localhost:3000",
                "Authorization", "Bearer " + tenantToken());
        assertThat(created.headers().firstValue("Access-Control-Expose-Headers").orElseThrow()).contains("Location");
    }

    @Test void monitoringSharesTheAuthenticatedQuotaWithIdentity() throws Exception {
        String auth = "Bearer " + tenantToken();
        for (int i = 0; i < 2; i++) {
            assertThat(request("GET", "/api/v1/organizations", null, "Authorization", auth).statusCode()).isEqualTo(200);
            assertThat(request("GET", SERVICE_PATH, null, "Authorization", auth).statusCode()).isEqualTo(200);
        }
        var rejected = request("GET", SERVICE_PATH, null, "Authorization", auth);
        assertThat(rejected.statusCode()).isEqualTo(429);
        assertThat(rejected.headers().firstValue("Retry-After")).isPresent();
        assertThat(MONITORING_REQUESTS.get()).isEqualTo(2);
    }

    @Test void monitoringRedisOutageFailsClosed() throws Exception {
        doReturn(Flux.error(new IllegalStateException("offline"))).when(redis).execute(any(RedisScript.class), anyList(), anyList());
        var response = request("GET", SERVICE_PATH, null, "Authorization", "Bearer " + tenantToken());
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.headers().firstValue("Retry-After")).contains("5");
        assertThat(MONITORING_REQUESTS.get()).isZero();
    }

    @Test void monitoringTransportFailuresAreSanitizedWithoutRetryingMutations() throws Exception {
        monitoringSlow = true;
        var timedOut = request("PATCH", SERVICE_PATH, "{}", "Authorization", "Bearer " + tenantToken());
        assertThat(timedOut.statusCode()).isEqualTo(504);
        assertThat(timedOut.body()).contains("Upstream response timed out").doesNotContain("127.0.0.1");
        assertThat(MONITORING_REQUESTS.get()).isEqualTo(1);
        monitoringSlow = false; monitoringDisconnect = true;
        var disconnected = request("PATCH", SERVICE_PATH, "{}", "Authorization", "Bearer " + tenantToken());
        assertThat(disconnected.statusCode()).isEqualTo(502);
        assertThat(disconnected.body()).contains("Upstream service is unavailable").doesNotContain("127.0.0.1");
        assertThat(MONITORING_REQUESTS.get()).isEqualTo(2);
    }

    @Test void forwardsTenIncidentContractsWithOriginalBearerBodyAndQuery() throws Exception {
        record Contract(String method, String path, String body) {}
        String id = INCIDENT_PATH;
        var contracts = List.of(
                new Contract("POST", INCIDENTS, "{\"title\":\"Queue\",\"severity\":\"HIGH\"}"),
                new Contract("GET", INCIDENTS + "?page=1&size=20&search=a%2Bb%20c", null),
                new Contract("GET", id, null),
                new Contract("PATCH", id, "{\"description\":null}"),
                new Contract("PATCH", id + "/status", "{\"status\":\"MITIGATED\"}"),
                new Contract("PUT", id + "/assignment", "{\"assignedTo\":null}"),
                new Contract("GET", id + "/timeline?page=2&size=5", null),
                new Contract("POST", id + "/notes", "{\"message\":\"Restored\"}"),
                new Contract("GET", id + "/alerts?page=1&size=10", null),
                new Contract("POST", id + "/alerts", "{\"alertId\":\"" + UUID.randomUUID() + "\"}"));
        for (var contract : contracts) {
            incidentStatus = contract.method().equals("POST") ? 201 : 200;
            String bearer = "Bearer " + tenantToken();
            var reply = request(contract.method(), contract.path(), contract.body(), "Authorization", bearer,
                    "Origin", "http://localhost:3000", "Content-Type", "application/json", "X-Correlation-ID", "incident-test",
                    "Cookie", "refresh=untrusted", "X-OpsPilot-CSRF", "1", "X-User-Id", "fake", "X-Role", "OWNER",
                    "X-OpsPilot-Service-Credential", "spoofed", "X-Organization-Id", "fake");
            assertThat(reply.statusCode()).as(contract.path()).isEqualTo(incidentStatus);
            var uri = java.net.URI.create(contract.path());
            assertThat(incidentRequest.method()).isEqualTo(contract.method());
            assertThat(incidentRequest.path()).isEqualTo(uri.getRawPath());
            assertThat(incidentRequest.query()).isEqualTo(uri.getRawQuery());
            assertThat(incidentRequest.body()).isEqualTo(Objects.toString(contract.body(), ""));
            assertThat(incidentRequest.headers().get("Authorization")).containsExactly(bearer);
            assertThat(incidentRequest.headers()).doesNotContainKeys("Cookie", "X-OpsPilot-CSRF", "X-User-Id",
                    "X-Role", "X-OpsPilot-Service-Credential", "X-Organization-Id");
            assertThat(reply.headers().firstValue("X-Correlation-ID")).contains("incident-test");
            if (contract.path().equals(INCIDENTS)) {
                assertThat(reply.headers().firstValue("Location")).contains(id);
                assertThat(reply.headers().firstValue("Access-Control-Expose-Headers").orElseThrow()).contains("Location");
            }
        }
        assertThat(VALIDATIONS.get()).isEqualTo(10);
        assertThat(INCIDENT_REQUESTS.get()).isEqualTo(10);
        assertThat(new GatewayRoutes().all()).filteredOn(r -> r.target() == GatewayRoutes.Target.INCIDENT)
                .hasSize(10).allMatch(r -> r.access() == GatewayRoutes.Access.PROTECTED);
    }

    @Test void requiresAuthenticatedLiveWorkspaceBeforeIncidentRouting() throws Exception {
        assertThat(request("GET", INCIDENTS, null).statusCode()).isEqualTo(401);
        assertThat(request("GET", INCIDENTS, null, "Authorization", "Bearer invalid").statusCode()).isEqualTo(401);
        assertThat(request("GET", INCIDENTS, null, "Authorization", "Bearer " + token()).statusCode()).isEqualTo(403);
        String bearer = "Bearer " + tenantToken();
        validationStatus = 401; // Identity rejects revoked sessions and stale membership with the same status.
        assertThat(request("POST", INCIDENTS, "{}", "Authorization", bearer).statusCode()).isEqualTo(401);
        validationStatus = 503;
        assertThat(request("GET", INCIDENT_PATH, null, "Authorization", bearer).statusCode()).isEqualTo(503);
        assertThat(INCIDENT_REQUESTS.get()).isZero();
    }

    @Test void incidentsShareTheExistingUserQuota() throws Exception {
        String bearer = "Bearer " + tenantToken();
        for (var path : List.of("/api/v1/organizations", SERVICE_PATH, INCIDENTS, INCIDENT_PATH)) {
            assertThat(request("GET", path, null, "Authorization", bearer).statusCode()).isEqualTo(200);
        }
        var limited = request("POST", INCIDENTS, "{}", "Authorization", bearer);
        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();
        assertThat(INCIDENT_REQUESTS.get()).isEqualTo(2);
    }

    @Test void incidentPreflightAllowsPatchAndPutButNoUnknownContracts() throws Exception {
        for (String method : List.of("PATCH", "PUT")) {
            var response = request("OPTIONS", INCIDENT_PATH + (method.equals("PUT") ? "/assignment" : "/status"),
                    null, "Origin", "http://localhost:3000", "Access-Control-Request-Method", method,
                    "Access-Control-Request-Headers", "authorization,content-type");
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Access-Control-Allow-Methods").orElseThrow()).contains(method);
        }
        for (var invalid : List.of("DELETE " + INCIDENT_PATH, "POST " + INCIDENT_PATH + "/timeline",
                "GET " + INCIDENTS + "/bad-id", "GET " + INCIDENT_PATH + "/notes",
                "GET " + INCIDENT_PATH + "/%61lerts", "GET " + INCIDENTS + "/", "POST " + INCIDENTS + "/correlate",
                "POST /internal/v1/identity/incident-assignees/validate", "GET /actuator/env")) {
            var parts = invalid.split(" ");
            assertThat(request(parts[0], parts[1], null, "Authorization", "Bearer " + tenantToken()).statusCode())
                    .as(invalid).isIn(400, 403, 404);
        }
        assertThat(INCIDENT_REQUESTS.get()).isZero();
        assertThat(REQUESTS.get()).isZero();
    }

    @Test void preservesIncidentProblemDetailsAndHeaders() throws Exception {
        for (int status : List.of(400, 401, 403, 404, 409, 503)) {
            incidentStatus = status;
            var response = request("PATCH", INCIDENT_PATH, "{}", "Authorization", "Bearer " + tenantToken());
            assertThat(response.statusCode()).isEqualTo(status);
            assertThat(response.body()).isEqualTo("{\"status\":" + status + ",\"detail\":\"Incident rejected.\"}");
            assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
            if (status == 503) assertThat(response.headers().firstValue("Retry-After")).contains("5");
            if (status == 401) assertThat(response.headers().firstValue("WWW-Authenticate")).contains("Bearer");
        }
    }

    @Test void sanitizesIncidentTimeoutAndDisconnectWithoutMutationRetries() throws Exception {
        incidentStatus = -2;
        var timeout = request("POST", INCIDENTS, "{}", "Authorization", "Bearer " + tenantToken());
        assertThat(timeout.statusCode()).isEqualTo(504);
        assertThat(timeout.body()).contains("Upstream response timed out").doesNotContain("127.0.0.1");
        incidentStatus = -1;
        var disconnect = request("PUT", INCIDENT_PATH + "/assignment", "{}", "Authorization", "Bearer " + tenantToken());
        assertThat(disconnect.statusCode()).isEqualTo(502);
        assertThat(disconnect.body()).contains("Upstream service is unavailable").doesNotContain("127.0.0.1");
        assertThat(INCIDENT_REQUESTS.get()).isEqualTo(2);
    }
}
