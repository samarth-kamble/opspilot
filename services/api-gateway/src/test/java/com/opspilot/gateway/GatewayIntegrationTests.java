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
        assertThat(new IdentityRoutes().all()).hasSize(39);
    }
}
