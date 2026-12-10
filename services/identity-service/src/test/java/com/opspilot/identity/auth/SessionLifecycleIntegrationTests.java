package com.opspilot.identity.auth;

import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import com.opspilot.identity.auth.ratelimit.RefreshRateLimiter;
import com.opspilot.identity.auth.token.AccessTokens;
import com.opspilot.identity.auth.token.OpaqueTokens;
import com.opspilot.identity.config.SessionSecurityProperties;
import com.opspilot.identity.support.PostgresIntegrationTest;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SessionLifecycleIntegrationTests extends PostgresIntegrationTest {
    private static final String PASSWORD = "lifecycle-test-passphrase";
    private static final String ORIGIN = "http://localhost:3000";
    @LocalServerPort int port;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired RefreshRateLimiter limiter;
    @Autowired SessionSecurityProperties properties;
    @Autowired JwtDecoder decoder;
    @MockitoSpyBean AccessTokens access;

    private record Auth(UUID user, UUID family, String email, String bearer, String cookie) {
        @Override public String toString() { return "Auth[redacted]"; }
    }

    @BeforeEach
    void clearDisposableRedis() {
        try (var connection = redis.getConnectionFactory().getConnection()) { connection.serverCommands().flushDb(); }
    }

    @Test
    void rotationPreservesLogicalIdentityExpiryAndSafeSessionListing() throws Exception {
        Auth auth = registerAndLogin();
        Instant deadline = expiry(auth.family());
        Instant created = jdbc.queryForObject("SELECT min(created_at) FROM sessions WHERE family_id = ?", OffsetDateTime.class, auth.family()).toInstant();
        UUID originalRow = jdbc.queryForObject("SELECT id FROM sessions WHERE family_id = ?", UUID.class, auth.family());
        String legacyBearer = access.issue(auth.user(), originalRow);
        HttpResponse<String> response = refresh(auth.cookie());
        assertThat(response.statusCode()).isEqualTo(200);
        assertNoStore(response);
        String replacement = cookie(response);
        assertThat(replacement).isNotEqualTo(auth.cookie());
        String bearer = json.readTree(response.body()).get("accessToken").asString();
        assertThat(decoder.decode(bearer).getClaimAsString("sid")).isEqualTo(auth.family().toString());
        assertThat(response.body()).doesNotContain(auth.cookie(), replacement, "token_hash", "refreshToken");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE family_id = ?", Integer.class, auth.family())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE family_id = ? AND rotated_at IS NOT NULL AND revoked_at IS NOT NULL", Integer.class, auth.family())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT token_hash FROM sessions WHERE family_id = ? AND revoked_at IS NULL", String.class, auth.family())).isEqualTo(OpaqueTokens.hash(replacement));
        assertThat(expiry(auth.family())).isEqualTo(deadline);
        assertThat(getSessions(auth.bearer()).statusCode()).isEqualTo(200);
        assertThat(getSessions(legacyBearer).statusCode()).isEqualTo(200);
        JsonNode listed = json.readTree(getSessions(bearer).body());
        assertThat(listed.size()).isEqualTo(1);
        assertThat(listed.get(0).size()).isEqualTo(5);
        assertThat(listed.get(0).get("id").asString()).isEqualTo(auth.family().toString());
        assertThat(Instant.parse(listed.get(0).get("createdAt").asString())).isEqualTo(created);
        assertThat(listed.toString()).doesNotContain("token", "hash", "password", auth.cookie(), replacement);
    }

    @Test
    void invalidMissingAndExpiredRefreshTokensAreRejectedWithoutReplacement() throws Exception {
        Auth auth = registerAndLogin();
        for (String token : new String[]{null, "malformed", new OpaqueTokens().generate()}) {
            HttpResponse<String> response = refresh(token);
            assertProblem(response, 401);
            assertCleared(response);
        }
        jdbc.update("UPDATE sessions SET expires_at = now() - interval '1 second' WHERE family_id = ?", auth.family());
        assertProblem(refresh(auth.cookie()), 401);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE family_id = ?", Integer.class, auth.family())).isEqualTo(1);
        assertProblem(getSessions(auth.bearer()), 401);
    }

    @Test
    void inactiveUsersCannotRefreshAndTheirFamilyIsRevoked() throws Exception {
        Auth auth = registerAndLogin();
        jdbc.update("UPDATE users SET is_active = false WHERE id = ?", auth.user());
        assertProblem(refresh(auth.cookie()), 401);
        assertNoActiveFamily(auth.family());
        assertProblem(getSessions(auth.bearer()), 401);
    }

    @Test
    void replayRevokesTheEntireFamilyEvenThoughTheResponseIsUnauthorized() throws Exception {
        Auth auth = registerAndLogin();
        HttpResponse<String> rotated = refresh(auth.cookie());
        String replacement = cookie(rotated);
        String bearer = json.readTree(rotated.body()).get("accessToken").asString();
        assertProblem(refresh(auth.cookie()), 401);
        assertNoActiveFamily(auth.family()); // A separate JDBC read proves error-path commit.
        assertProblem(getSessions(bearer), 401);
        assertProblem(getSessions(auth.bearer()), 401);
        assertProblem(refresh(replacement), 401);
    }

    @Test
    void concurrentRefreshCreatesOneReplacementThenRevokesItOnStrictReuseDetection() throws Exception {
        Auth auth = registerAndLogin();
        CyclicBarrier start = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Callable<HttpResponse<String>> call = () -> { start.await(5, TimeUnit.SECONDS); return refresh(auth.cookie()); };
            var a = executor.submit(call);
            var b = executor.submit(call);
            HttpResponse<String> first = a.get(20, TimeUnit.SECONDS), second = b.get(20, TimeUnit.SECONDS);
            assertThat(new int[]{first.statusCode(), second.statusCode()}).containsExactlyInAnyOrder(200, 401);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE family_id = ?", Integer.class, auth.family())).isEqualTo(2);
            assertNoActiveFamily(auth.family());
            String winner = json.readTree(first.statusCode() == 200 ? first.body() : second.body()).get("accessToken").asString();
            assertProblem(getSessions(winner), 401);
        }
    }

    @Test
    void signingFailureRollsBackRevocationAndReplacementTogether() throws Exception {
        Auth auth = registerAndLogin();
        doThrow(new IllegalStateException("Synthetic signing failure")).when(access)
                .issue(eq(auth.user()), eq(auth.family()), any(Instant.class));
        HttpResponse<String> failed = refresh(auth.cookie());
        assertProblem(failed, 500);
        assertThat(failed.headers().allValues("set-cookie")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE family_id = ?", Integer.class, auth.family())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE family_id = ? AND revoked_at IS NULL AND rotated_at IS NULL", Integer.class, auth.family())).isEqualTo(1);
        doCallRealMethod().when(access).issue(eq(auth.user()), eq(auth.family()), any(Instant.class));
        assertThat(refresh(auth.cookie()).statusCode()).isEqualTo(200);
    }

    @Test
    void rotationCannotExtendTheAbsoluteDeadlineOrAccessTokenBeyondIt() throws Exception {
        Auth auth = registerAndLogin();
        Instant deadline = Instant.now().plusSeconds(90).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        jdbc.update("UPDATE sessions SET expires_at = ? WHERE family_id = ?", OffsetDateTime.ofInstant(deadline, ZoneOffset.UTC), auth.family());
        HttpResponse<String> first = refresh(auth.cookie());
        HttpResponse<String> second = refresh(cookie(first));
        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(expiry(auth.family())).isEqualTo(deadline);
        assertThat(jdbc.queryForObject("SELECT count(DISTINCT expires_at) FROM sessions WHERE family_id = ?", Integer.class, auth.family())).isEqualTo(1);
        assertThat(decoder.decode(json.readTree(second.body()).get("accessToken").asString()).getExpiresAt()).isEqualTo(deadline);
        assertThat(json.readTree(second.body()).get("expiresIn").asLong()).isBetween(1L, 90L);
        assertThat(second.headers().firstValue("set-cookie").orElseThrow()).doesNotContain("Max-Age=604800");
    }

    @Test
    void logoutIsIdempotentClearsCookieAndInvalidatesEveryTokenInTheFamily() throws Exception {
        Auth auth = registerAndLogin();
        HttpResponse<String> rotated = refresh(auth.cookie());
        String current = cookie(rotated);
        for (String token : new String[]{current, current, auth.cookie(), null}) {
            HttpResponse<String> response = cookieCall("/api/v1/auth/logout", token, ORIGIN, "1", "application/json", null);
            assertThat(response.statusCode()).isEqualTo(204);
            assertNoStore(response);
            assertCleared(response);
        }
        assertNoActiveFamily(auth.family());
        assertProblem(getSessions(json.readTree(rotated.body()).get("accessToken").asString()), 401);
        assertProblem(refresh(current), 401);
    }

    @Test
    void logoutAllRequiresBearerAndRevokesAllFamiliesForItsSubject() throws Exception {
        Auth auth = registerAndLogin(), other = registerAndLogin();
        Auth second = login(auth.email());
        assertProblem(bearerCall("POST", "/api/v1/auth/logout-all", null), 401);
        HttpResponse<String> response = bearerCall("POST", "/api/v1/auth/logout-all", auth.bearer());
        assertThat(response.statusCode()).isEqualTo(204);
        assertCleared(response);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE user_id = ? AND revoked_at IS NULL", Integer.class, auth.user())).isZero();
        assertProblem(getSessions(auth.bearer()), 401);
        assertProblem(getSessions(second.bearer()), 401);
        assertThat(getSessions(other.bearer()).statusCode()).isEqualTo(200);
        assertThat(getSessions(login(auth.email()).bearer()).statusCode()).isEqualTo(200);
    }

    @Test
    void sessionAdministrationIsOwnerScopedAndSupportsIndividualRevocation() throws Exception {
        Auth auth = registerAndLogin(), foreign = registerAndLogin();
        assertProblem(getSessions(null), 401);
        HttpResponse<String> listed = bearerCall("GET", "/api/v1/auth/sessions?userId=" + foreign.user(), auth.bearer());
        assertThat(listed.statusCode()).isEqualTo(200);
        assertThat(listed.body()).contains(auth.family().toString()).doesNotContain(foreign.family().toString());
        assertProblem(bearerCall("DELETE", "/api/v1/auth/sessions/" + foreign.family(), auth.bearer()), 404);
        assertProblem(bearerCall("DELETE", "/api/v1/auth/sessions/" + UUID.randomUUID(), auth.bearer()), 404);
        assertThat(getSessions(foreign.bearer()).statusCode()).isEqualTo(200);
        assertThat(bearerCall("DELETE", "/api/v1/auth/sessions/" + auth.family(), auth.bearer()).statusCode()).isEqualTo(204);
        assertProblem(getSessions(auth.bearer()), 401);
        assertNoActiveFamily(auth.family());
        assertProblem(getSessions(access.issue(auth.user(), foreign.family())), 401);
    }

    @Test
    void cookieOperationsRequireExactOriginCustomHeaderAndJson() throws Exception {
        Auth auth = registerAndLogin();
        for (String path : List.of("/api/v1/auth/refresh", "/api/v1/auth/logout")) {
            assertProblem(cookieCall(path, auth.cookie(), null, "1", "application/json", null), 403);
            assertProblem(cookieCall(path, auth.cookie(), ORIGIN, null, "application/json", null), 403);
            assertProblem(cookieCall(path, auth.cookie(), "http://localhost:3000.evil.example", "1", "application/json", null), 403);
            assertProblem(cookieCall(path, auth.cookie(), "null", "1", "application/json", null), 403);
            assertProblem(cookieCall(path, auth.cookie(), ORIGIN, "1", "text/plain", null), 403);
            assertProblem(cookieCall(path, auth.cookie(), ORIGIN, "1", "application/json", "cross-site"), 403);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE family_id = ? AND revoked_at IS NULL", Integer.class, auth.family())).isEqualTo(1);
        assertThat(refresh(auth.cookie()).statusCode()).isEqualTo(200);
    }

    @Test
    void cookieRefreshAndRepeatedLogoutIgnoreStaleAuthorizationHeaders() throws Exception {
        Auth auth = registerAndLogin();
        var refreshed = send(HttpRequest.newBuilder(URI.create(base() + "/api/v1/auth/refresh"))
                .timeout(Duration.ofSeconds(15)).header("Cookie", "opspilot_refresh=" + auth.cookie())
                .header("Authorization", "Bearer invalid-or-expired-access-token")
                .header("Origin", ORIGIN).header("X-OpsPilot-CSRF", "1").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.noBody()).build());
        assertThat(refreshed.statusCode()).isEqualTo(200);
        for (int i = 0; i < 2; i++) {
            var loggedOut = send(HttpRequest.newBuilder(URI.create(base() + "/api/v1/auth/logout"))
                    .timeout(Duration.ofSeconds(15)).header("Cookie", "opspilot_refresh=" + cookie(refreshed))
                    .header("Authorization", "Bearer " + auth.bearer())
                    .header("Origin", ORIGIN).header("X-OpsPilot-CSRF", "1").header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.noBody()).build());
            assertThat(loggedOut.statusCode()).isEqualTo(204);
            assertCleared(loggedOut);
        }
    }

    @Test
    void corsAllowsOnlyExplicitTrustedOriginsWithCredentials() throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base() + "/api/v1/auth/refresh"))
                .header("Origin", ORIGIN).header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "content-type,x-opspilot-csrf")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build();
        HttpResponse<String> response = send(request);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("access-control-allow-origin").orElseThrow()).isEqualTo(ORIGIN);
        assertThat(response.headers().firstValue("access-control-allow-credentials").orElseThrow()).isEqualTo("true");
    }

    @Test
    void refreshIsRateLimitedWithoutRotatingOrClearingTheCurrentCookie() throws Exception {
        Auth auth = registerAndLogin();
        for (int i = 0; i < properties.refreshTokenLimit(); i++) limiter.check(auth.cookie(), "127.0.0.1");
        HttpResponse<String> limited = refresh(auth.cookie());
        assertProblem(limited, 429);
        assertThat(limited.headers().firstValue("retry-after")).isPresent();
        assertThat(limited.headers().allValues("set-cookie")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE family_id = ?", Integer.class, auth.family())).isEqualTo(1);
    }

    @Test
    void redisFailureBlocksRefreshWithoutConsumingTheToken() throws Exception {
        Auth auth = registerAndLogin();
        redis.execute((org.springframework.data.redis.core.RedisCallback<Object>) connection -> connection.execute("ACL",
                "SETUSER".getBytes(), "default".getBytes(), "-eval".getBytes(), "-evalsha".getBytes()));
        try {
            assertProblem(refresh(auth.cookie()), 503);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE family_id = ? AND revoked_at IS NULL", Integer.class, auth.family())).isEqualTo(1);
        } finally {
            redis.execute((org.springframework.data.redis.core.RedisCallback<Object>) connection -> connection.execute("ACL",
                    "SETUSER".getBytes(), "default".getBytes(), "+eval".getBytes(), "+evalsha".getBytes()));
        }
        assertThat(refresh(auth.cookie()).statusCode()).isEqualTo(200);
    }

    @Test
    void databaseAllowsOnlyOneUnrevokedTokenPerFamily() throws Exception {
        Auth auth = registerAndLogin();
        assertThatThrownBy(() -> jdbc.update("INSERT INTO sessions(id,user_id,family_id,token_hash,expires_at) VALUES (?,?,?,?,now() + interval '1 day')",
                UUID.randomUUID(), auth.user(), auth.family(), OpaqueTokens.hash(new OpaqueTokens().generate())))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private Auth registerAndLogin() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        var request = HttpRequest.newBuilder(URI.create(base() + "/api/v1/auth/register"))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(
                        Map.of("name", "Lifecycle", "email", email, "password", PASSWORD)))).build();
        assertThat(send(request).statusCode()).isEqualTo(201);
        return login(email);
    }
    private Auth login(String email) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base() + "/api/v1/auth/login"))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(
                        Map.of("email", email, "password", PASSWORD)))).build();
        HttpResponse<String> response = send(request);
        assertThat(response.statusCode()).isEqualTo(200);
        var body = json.readTree(response.body());
        String bearer = body.get("accessToken").asString();
        return new Auth(UUID.fromString(body.get("user").get("id").asString()),
                UUID.fromString(decoder.decode(bearer).getClaimAsString("sid")), email, bearer, cookie(response));
    }
    private HttpResponse<String> refresh(String cookie) throws Exception {
        return cookieCall("/api/v1/auth/refresh", cookie, ORIGIN, "1", "application/json", null);
    }
    private HttpResponse<String> cookieCall(String path, String cookie, String origin, String csrf, String contentType, String site) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base() + path)).timeout(Duration.ofSeconds(15)).POST(HttpRequest.BodyPublishers.noBody());
        if (cookie != null) request.header("Cookie", "opspilot_refresh=" + cookie);
        if (origin != null) request.header("Origin", origin);
        if (csrf != null) request.header("X-OpsPilot-CSRF", csrf);
        if (contentType != null) request.header("Content-Type", contentType);
        if (site != null) request.header("Sec-Fetch-Site", site);
        return send(request.build());
    }
    private HttpResponse<String> getSessions(String bearer) throws Exception { return bearerCall("GET", "/api/v1/auth/sessions", bearer); }
    private HttpResponse<String> bearerCall(String method, String path, String bearer) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base() + path)).method(method, HttpRequest.BodyPublishers.noBody());
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        return send(request.build());
    }
    private HttpResponse<String> send(HttpRequest request) throws Exception {
        try (var client = HttpClient.newHttpClient()) { return client.send(request, HttpResponse.BodyHandlers.ofString()); }
    }
    private String base() { return "http://127.0.0.1:" + port; }
    private String cookie(HttpResponse<String> response) {
        return response.headers().firstValue("set-cookie").orElseThrow().split(";")[0].substring("opspilot_refresh=".length());
    }
    private Instant expiry(UUID family) {
        return jdbc.queryForObject("SELECT expires_at FROM sessions WHERE family_id = ? AND revoked_at IS NULL", OffsetDateTime.class, family).toInstant();
    }
    private void assertNoActiveFamily(UUID family) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE family_id = ? AND revoked_at IS NULL", Integer.class, family)).isZero();
    }
    private void assertCleared(HttpResponse<String> response) {
        assertThat(response.headers().firstValue("set-cookie").orElseThrow())
                .contains("opspilot_refresh=;", "Max-Age=0", "Path=/api/v1/auth", "HttpOnly", "Secure", "SameSite=Strict");
    }
    private void assertNoStore(HttpResponse<String> response) { assertThat(response.headers().firstValue("cache-control").orElse("")).contains("no-store"); }
    private void assertProblem(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertNoStore(response);
        assertThat(response.headers().firstValue("content-type").orElse("")).startsWith("application/problem+json");
        assertThat(json.readTree(response.body()).get("status").asInt()).isEqualTo(status);
    }
}
