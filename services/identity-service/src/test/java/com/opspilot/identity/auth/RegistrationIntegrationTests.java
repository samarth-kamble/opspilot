package com.opspilot.identity.auth;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;

import com.opspilot.identity.auth.dto.RegisterRequest;
import com.opspilot.identity.support.PostgresIntegrationTest;
import com.opspilot.identity.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RegistrationIntegrationTests extends PostgresIntegrationTest {
    private static final String PASSWORD = "a-secure-test-passphrase";
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwords;
    @Autowired JsonMapper json;
    @MockitoSpyBean UserRepository users;

    @Test
    void registrationPersistsOnlyTheHashAndReturnsOnlyPublicFields() throws Exception {
        String email = email();
        HttpResponse<String> response = register(Map.of("name", " Test User ", "email", "  " + email.toUpperCase() + "  ", "password", PASSWORD));
        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode body = json.readTree(response.body());
        assertThat(body.size()).isEqualTo(4);
        assertThat(body.get("name").asString()).isEqualTo("Test User");
        assertThat(body.get("email").asString()).isEqualTo(email);
        assertThat(body.get("emailVerified").asBoolean()).isFalse();
        UUID id = UUID.fromString(body.get("id").asString());
        Map<String, Object> account = jdbc.queryForMap("SELECT * FROM accounts WHERE user_id = ?", id);
        assertThat(account.get("provider_id")).isEqualTo("credential");
        assertThat(account.get("account_id")).isEqualTo(id.toString());
        String hash = (String) account.get("password_hash");
        assertThat(hash).startsWith("$2a$12$").isNotEqualTo(PASSWORD);
        assertThat(passwords.matches(PASSWORD, hash)).isTrue();
        assertThat(passwords.matches("a-different-test-passphrase", hash)).isFalse();
        assertThat(account.get("access_token")).isNull();
        assertThat(account.get("refresh_token")).isNull();
        assertThat(account.get("id_token")).isNull();
        assertThat(response.body()).doesNotContain(PASSWORD, hash, "password", "token");
        assertThat(response.headers().allValues("set-cookie")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT email_verified FROM users WHERE id = ?", Boolean.class, id)).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM memberships WHERE user_id = ?", Integer.class, id)).isZero();
    }

    @Test
    void duplicateNormalizedEmailReturnsConflictWithoutSensitiveData() throws Exception {
        String email = email();
        assertThat(register(request(email)).statusCode()).isEqualTo(201);
        HttpResponse<String> duplicate = register(request(" " + email.toUpperCase() + " "));
        assertProblem(duplicate, 409);
        assertThat(duplicate.body()).doesNotContain(PASSWORD, email, "password_hash", "$2a$");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class, email)).isEqualTo(1);
    }

    @Test
    void concurrentRegistrationsAreResolvedByTheDatabaseConstraint() throws Exception {
        String email = email();
        CyclicBarrier checkedEmail = new CyclicBarrier(2);
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            checkedEmail.await(15, TimeUnit.SECONDS);
            return result;
        }).when(users).findByEmail(email);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<HttpResponse<String>> first = executor.submit(() -> register(request(email)));
            Future<HttpResponse<String>> second = executor.submit(() -> register(request(email)));
            HttpResponse<String> a = first.get(30, TimeUnit.SECONDS);
            HttpResponse<String> b = second.get(30, TimeUnit.SECONDS);
            assertThat(new int[]{a.statusCode(), b.statusCode()}).containsExactlyInAnyOrder(201, 409);
            assertProblem(a.statusCode() == 409 ? a : b, 409);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class, email)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM accounts a JOIN users u ON u.id = a.user_id WHERE u.email = ?", Integer.class, email)).isEqualTo(1);
        }
    }

    @Test
    void invalidRequestsAndMalformedJsonReturnSanitizedProblems() throws Exception {
        for (Map<String, String> body : java.util.List.of(
                Map.of("email", email(), "password", PASSWORD),
                Map.of("name", " ", "email", email(), "password", PASSWORD),
                Map.of("name", "a".repeat(151), "email", email(), "password", PASSWORD),
                Map.of("name", "Test", "email", "invalid", "password", PASSWORD),
                Map.of("name", "Test", "email", "a".repeat(250) + "@example.com", "password", PASSWORD),
                Map.of("name", "Test", "email", email(), "password", "short-secret"),
                Map.of("name", "Test", "email", email()),
                Map.of("name", "Test", "email", email(), "password", " ".repeat(15)))) {
            HttpResponse<String> response = register(body);
            assertProblem(response, 400);
            assertThat(response.body()).doesNotContain(PASSWORD, "short-secret", "rejectedValue");
        }
        HttpResponse<String> malformed = send("POST", "/api/v1/auth/register", "{\"password\":\"" + PASSWORD + "\",");
        assertProblem(malformed, 400);
        assertThat(malformed.body()).doesNotContain(PASSWORD);
    }

    @Test
    void bcryptByteLimitIsEnforcedWithoutTruncation() throws Exception {
        for (String password : java.util.List.of("a".repeat(73), "é".repeat(37), "😀".repeat(19), "😀".repeat(14))) {
            HttpResponse<String> response = register(Map.of("name", "Test", "email", email(), "password", password));
            assertProblem(response, 400);
            assertThat(response.body()).doesNotContain(password);
        }
        for (String password : java.util.List.of("a".repeat(15), "a".repeat(72), "😀".repeat(18))) {
            String email = email();
            HttpResponse<String> response = register(Map.of("name", "Test", "email", email, "password", password));
            assertThat(response.statusCode()).isEqualTo(201);
            String hash = jdbc.queryForObject("SELECT a.password_hash FROM accounts a JOIN users u ON u.id = a.user_id WHERE u.email = ?", String.class, email);
            assertThat(passwords.matches(password, hash)).isTrue();
        }
    }

    @Test
    void accountInsertFailureRollsBackTheUserInsert() throws Exception {
        String email = email();
        jdbc.execute("""
                CREATE FUNCTION test_reject_registration_account() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'Synthetic account insert failure';
                END;
                $$
                """);
        jdbc.execute("CREATE TRIGGER test_reject_registration_account BEFORE INSERT ON accounts FOR EACH ROW EXECUTE FUNCTION test_reject_registration_account()");
        try {
            HttpResponse<String> response = register(request(email));
            assertProblem(response, 500);
            assertThat(response.body()).doesNotContain(PASSWORD, "Synthetic", "accounts", "$2a$");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class, email)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM accounts a JOIN users u ON u.id = a.user_id WHERE u.email = ?", Integer.class, email)).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER test_reject_registration_account ON accounts");
            jdbc.execute("DROP FUNCTION test_reject_registration_account()");
        }
    }

    @Test
    void unimplementedEndpointsAreDeniedWithoutLoginRedirects() throws Exception {
        for (String path : java.util.List.of("/api/v1/users", "/api/v1/auth/login", "/actuator/env", "/login", "/logout")) {
            HttpResponse<String> response = send("GET", path, null);
            assertProblem(response, 403);
            assertThat(response.headers().allValues("location")).isEmpty();
        }
        assertProblem(send("GET", "/api/v1/auth/register", null), 403);
        assertProblem(send("POST", "/api/v1/auth/login", "{}"), 400);
    }

    @Test
    void requestDtoCannotAccidentallySerializeOrPrintPassword() {
        RegisterRequest request = new RegisterRequest("Test", email(), PASSWORD);
        assertThat(request.toString()).doesNotContain(PASSWORD);
        assertThat(json.writeValueAsString(request)).doesNotContain(PASSWORD, "password");
    }

    private Map<String, String> request(String email) {
        return Map.of("name", "Test", "email", email, "password", PASSWORD);
    }

    private String email() { return UUID.randomUUID() + "@example.com"; }

    private HttpResponse<String> register(Map<String, String> body) throws Exception {
        return send("POST", "/api/v1/auth/register", json.writeValueAsString(body));
    }

    private HttpResponse<String> send(String method, String path, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(25));
        if (body == null) request.method(method, HttpRequest.BodyPublishers.noBody());
        else request.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body));
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private void assertProblem(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("content-type").orElse("")).startsWith("application/problem+json");
        JsonNode body = json.readTree(response.body());
        assertThat(body.get("status").asInt()).isEqualTo(status);
        assertThat(body.has("title")).isTrue();
        assertThat(body.has("detail")).isTrue();
    }
}
