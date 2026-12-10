package com.opspilot.identity.auth;

import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import com.nimbusds.jose.jwk.RSAKey;
import com.opspilot.identity.auth.exception.*;
import com.opspilot.identity.auth.ratelimit.LoginRateLimiter;
import com.opspilot.identity.auth.token.OpaqueTokens;
import com.opspilot.identity.config.AuthProperties;
import com.opspilot.identity.support.PostgresIntegrationTest;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LoginIntegrationTests extends PostgresIntegrationTest {
    private static final String PASSWORD = "a-login-test-passphrase";
    @LocalServerPort int port;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired LoginRateLimiter limiter;
    @Autowired AuthProperties properties;
    @Autowired JwtDecoder decoder;
    @Autowired JwtEncoder encoder;
    @Autowired RSAKey signingKey;
    @MockitoSpyBean PasswordEncoder passwords;

    @BeforeEach
    void resetOnlyDisposableRedis() {
        try (var connection = redis.getConnectionFactory().getConnection()) {
            connection.serverCommands().flushDb();
        }
    }

    @Test
    void successfulLoginIssuesValidatedAccessTokenAndHashedRefreshSession() throws Exception {
        String email = email();
        UUID user = register(email);
        Instant before = Instant.now();
        HttpResponse<String> response = login("  " + email.toUpperCase() + "  ", PASSWORD, "Agent/" + "x".repeat(800));
        assertThat(response.statusCode()).isEqualTo(200);
        assertNoStore(response);
        JsonNode body = json.readTree(response.body());
        assertThat(body.size()).isEqualTo(4);
        assertThat(body.get("tokenType").asString()).isEqualTo("Bearer");
        assertThat(body.get("expiresIn").asLong()).isEqualTo(900);
        assertThat(body.get("user").size()).isEqualTo(4);
        assertThat(body.get("user").get("email").asString()).isEqualTo(email);
        assertThat(body.get("user").get("emailVerified").asBoolean()).isFalse();
        String access = body.get("accessToken").asString();
        Jwt jwt = decoder.decode(access);
        assertThat(jwt.getSubject()).isEqualTo(user.toString());
        assertThat(jwt.getIssuer().toString()).isEqualTo(properties.issuer());
        assertThat(jwt.getAudience()).containsExactly(properties.audience());
        assertThat(jwt.getHeaders()).containsEntry("alg", "RS256").containsEntry("kid", signingKey.getKeyID());
        assertThat(jwt.getClaims().keySet()).containsExactlyInAnyOrder("sub", "iss", "aud", "iat", "exp", "jti", "sid");
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt()).getSeconds()).isEqualTo(900);
        assertThat(UUID.fromString(jwt.getId())).isNotNull();
        UUID sessionId = UUID.fromString(jwt.getClaimAsString("sid"));
        String cookie = response.headers().firstValue("set-cookie").orElseThrow();
        assertThat(cookie).contains("HttpOnly", "Secure", "SameSite=Strict", "Path=/api/v1/auth", "Max-Age=604800");
        String refresh = cookie.substring("opspilot_refresh=".length()).split(";")[0];
        assertThat(Base64.getUrlDecoder().decode(refresh)).hasSize(32);
        Map<String, Object> session = jdbc.queryForMap("SELECT * FROM sessions WHERE family_id = ?", sessionId);
        assertThat(session.get("user_id")).isEqualTo(user);
        assertThat(session.get("token_hash")).isEqualTo(OpaqueTokens.hash(refresh)).isNotEqualTo(refresh);
        assertThat(session.get("family_id")).isEqualTo(sessionId);
        assertThat(session.get("id")).isNotEqualTo(sessionId);
        assertThat(session.get("active_organization_id")).isNull();
        assertThat(session.get("revoked_at")).isNull();
        assertThat((String) session.get("user_agent")).hasSize(512);
        assertThat(session.get("ip_address").toString()).isIn("127.0.0.1", "127.0.0.1/32");
        Instant expiry = jdbc.queryForObject("SELECT expires_at FROM sessions WHERE id = ?", OffsetDateTime.class, session.get("id")).toInstant();
        assertThat(expiry).isAfter(before.plus(Duration.ofDays(7)).minusSeconds(2))
                .isBefore(Instant.now().plus(Duration.ofDays(7)).plusSeconds(1));
        assertThat(response.body()).doesNotContain(PASSWORD, refresh, "password_hash", "refreshToken", "token_hash");
        HttpResponse<String> again = login(email, PASSWORD, "Test");
        Jwt second = decoder.decode(json.readTree(again.body()).get("accessToken").asString());
        assertThat(second.getId()).isNotEqualTo(jwt.getId());
        assertThat(second.getClaimAsString("sid")).isNotEqualTo(sessionId.toString());
        assertThat(jdbc.queryForObject("SELECT count(DISTINCT family_id) FROM sessions WHERE user_id = ?", Integer.class, user)).isEqualTo(2);
    }

    @Test
    void invalidInactiveAndMissingCredentialAccountsHaveTheSameErrorAndDoBcryptWork() throws Exception {
        String known = email(), inactive = email(), missing = email();
        UUID user = register(known), inactiveId = register(inactive), missingId = register(missing);
        jdbc.update("UPDATE users SET is_active = false WHERE id = ?", inactiveId);
        jdbc.update("DELETE FROM accounts WHERE user_id = ?", missingId);
        JsonNode generic = null;
        for (String email : List.of(known, email(), inactive, missing)) {
            clearInvocations(passwords);
            String supplied = email.equals(known) ? "incorrect-password" : PASSWORD;
            HttpResponse<String> response = login(email, supplied, "Test");
            assertProblem(response, 401);
            verify(passwords, times(1)).matches(anyString(), anyString());
            JsonNode problem = json.readTree(response.body());
            if (generic == null) generic = problem;
            else assertThat(problem).isEqualTo(generic);
            assertThat(response.headers().allValues("set-cookie")).isEmpty();
            assertThat(response.body()).doesNotContain(PASSWORD, "incorrect-password", known, inactive, missing);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE user_id IN (?,?,?)", Integer.class, user, inactiveId, missingId)).isZero();
    }

    @Test
    void malformedLoginRequestsAreValidatedAndCannotCreateSessions() throws Exception {
        long before = jdbc.queryForObject("SELECT count(*) FROM sessions", Long.class);
        assertProblem(post("/api/v1/auth/login", Map.of("email", "invalid", "password", PASSWORD), null), 400);
        assertProblem(post("/api/v1/auth/login", Map.of("email", email()), null), 400);
        assertProblem(login(email(), "é".repeat(40), "Test"), 401);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions", Long.class)).isEqualTo(before);
    }

    @Test
    void jwksExposesOnlyPublicMaterialAndBearerValidationRejectsInvalidTokens() throws Exception {
        HttpResponse<String> response = get("/.well-known/jwks.json", null);
        assertThat(response.statusCode()).isEqualTo(200);
        var key = json.readTree(response.body()).get("keys").get(0);
        assertThat(key.get("kid").asString()).isEqualTo(signingKey.computeThumbprint().toString());
        assertThat(key.has("n")).isTrue();
        assertThat(key.has("e")).isTrue();
        for (String privateField : List.of("d", "p", "q", "dp", "dq", "qi")) assertThat(key.has(privateField)).isFalse();
        String valid = mint(properties.issuer(), properties.audience(), Instant.now(), Instant.now().plusSeconds(900));
        assertThat(decoder.decode(valid)).isNotNull();
        assertProblem(get("/api/v1/users", valid), 401); // Signature alone is insufficient without a live session.
        String[] parts = valid.split("\\.");
        parts[2] = (parts[2].startsWith("A") ? "B" : "A") + parts[2].substring(1);
        for (String invalid : List.of(String.join(".", parts),
                mint("https://wrong-issuer.example", properties.audience(), Instant.now(), Instant.now().plusSeconds(900)),
                mint(properties.issuer(), "wrong-audience", Instant.now(), Instant.now().plusSeconds(900)),
                mint(properties.issuer(), properties.audience(), Instant.now().minusSeconds(300), Instant.now().minusSeconds(120)))) {
            assertThatThrownBy(() -> decoder.decode(invalid)).isInstanceOf(JwtException.class);
            assertProblem(get("/.well-known/jwks.json", invalid), 401);
        }
    }

    @Test
    void accountRateLimitUsesNormalizedIdentifierAndReturnsRetryAfterWithoutSession() throws Exception {
        String email = email();
        UUID id = register(email);
        for (int i = 0; i < properties.accountLimit(); i++) limiter.check("  " + email.toUpperCase() + "  ", "127.0.0.1");
        HttpResponse<String> response = login(email, PASSWORD, "Test");
        assertProblem(response, 429);
        assertThat(Long.parseLong(response.headers().firstValue("retry-after").orElseThrow())).isBetween(1L, properties.rateWindow().toSeconds());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE user_id = ?", Integer.class, id)).isZero();
    }

    @Test
    void ipRateLimitCannotBeBypassedUsingForwardedHeaders() throws Exception {
        String email = email();
        register(email);
        for (int i = 0; i < properties.ipLimit(); i++) limiter.check(email(), "127.0.0.1");
        HttpResponse<String> response = post("/api/v1/auth/login", Map.of("email", email, "password", PASSWORD), "203.0.113.9");
        assertProblem(response, 429);
    }

    @Test
    void redisLimiterIsAtomicAndExpiresWithoutPermanentLockout() throws Exception {
        AuthProperties shortWindow = new AuthProperties(properties.issuer(), properties.audience(),
                properties.privateKey(), properties.publicKey(), properties.accessTtl(), properties.refreshTtl(),
                3, 100, Duration.ofSeconds(1));
        LoginRateLimiter limited = new LoginRateLimiter(redis, shortWindow);
        String email = email();
        try (var executor = Executors.newFixedThreadPool(8)) {
            List<Callable<Boolean>> tasks = new ArrayList<>();
            for (int i = 0; i < 12; i++) tasks.add(() -> {
                try { limited.check(email, "192.0.2.1"); return true; }
                catch (LoginRateLimitException rejected) { return false; }
            });
            long allowed = 0;
            for (Future<Boolean> result : executor.invokeAll(tasks)) if (result.get()) allowed++;
            assertThat(allowed).isEqualTo(3);
        }
        String key = "opspilot:identity:login:account:" + OpaqueTokens.hash(email);
        assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(1L, 1000L);
        Thread.sleep(1100);
        assertThatCode(() -> limited.check(email, "192.0.2.1")).doesNotThrowAnyException();
    }

    @Test
    void redisErrorsFailClosedWithServiceUnavailableAndNoSession() throws Exception {
        String email = email();
        UUID user = register(email);
        redis.execute((org.springframework.data.redis.core.RedisCallback<Object>) connection -> connection.execute("ACL",
                "SETUSER".getBytes(), "default".getBytes(), "-eval".getBytes(), "-evalsha".getBytes()));
        try {
            HttpResponse<String> response = login(email, PASSWORD, "Test");
            assertProblem(response, 503);
            assertThat(response.headers().firstValue("retry-after").orElseThrow()).isEqualTo("5");
            assertThat(response.headers().allValues("set-cookie")).isEmpty();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE user_id = ?", Integer.class, user)).isZero();
        } finally {
            redis.execute((org.springframework.data.redis.core.RedisCallback<Object>) connection -> connection.execute("ACL",
                    "SETUSER".getBytes(), "default".getBytes(), "+eval".getBytes(), "+evalsha".getBytes()));
        }
    }

    private UUID register(String email) throws Exception {
        HttpResponse<String> response = post("/api/v1/auth/register", Map.of("name", "Login Test", "email", email, "password", PASSWORD), null);
        assertThat(response.statusCode()).isEqualTo(201);
        return UUID.fromString(json.readTree(response.body()).get("id").asString());
    }

    private HttpResponse<String> login(String email, String password, String agent) throws Exception {
        return send("POST", "/api/v1/auth/login", json.writeValueAsString(Map.of("email", email, "password", password)), null, null, agent);
    }
    private HttpResponse<String> post(String path, Map<String, String> body, String forwarded) throws Exception {
        return send("POST", path, json.writeValueAsString(body), null, forwarded, "Test");
    }
    private HttpResponse<String> get(String path, String bearer) throws Exception {
        return send("GET", path, null, bearer, null, "Test");
    }
    private HttpResponse<String> send(String method, String path, String body, String bearer, String forwarded, String agent) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(15))
                .header("User-Agent", agent);
        if (body == null) builder.GET();
        else builder.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body));
        if (bearer != null) builder.header("Authorization", "Bearer " + bearer);
        if (forwarded != null) builder.header("X-Forwarded-For", forwarded).header("Forwarded", "for=" + forwarded);
        try (var client = HttpClient.newHttpClient()) { return client.send(builder.build(), HttpResponse.BodyHandlers.ofString()); }
    }
    private String mint(String issuer, String audience, Instant issued, Instant expiry) {
        var claims = JwtClaimsSet.builder().subject(UUID.randomUUID().toString()).issuer(issuer)
                .audience(List.of(audience)).issuedAt(issued).expiresAt(expiry).id(UUID.randomUUID().toString())
                .claim("sid", UUID.randomUUID().toString()).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256)
                .keyId(signingKey.getKeyID()).build(), claims)).getTokenValue();
    }
    private void assertProblem(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("content-type").orElse("")).startsWith("application/problem+json");
        assertThat(json.readTree(response.body()).get("status").asInt()).isEqualTo(status);
        if (response.uri().getPath().startsWith("/api/v1/auth/")) assertNoStore(response);
    }
    private void assertNoStore(HttpResponse<?> response) {
        assertThat(response.headers().firstValue("cache-control").orElse("")).contains("no-store");
    }
    private String email() { return UUID.randomUUID() + "@example.com"; }
}
