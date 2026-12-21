package com.opspilot.identity.auth;

import com.opspilot.identity.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles("local-dev")
class GatewaySessionValidationIntegrationTests extends PostgresIntegrationTest {
    static final String SERVICE = "synthetic-gateway-test-credential-32-characters";
    static final String MONITORING = "synthetic-monitoring-test-credential-32-characters";
    static final String INCIDENT = UUID.randomUUID().toString();
    static final String PATH = "/internal/v1/identity/sessions/validate";
    @DynamicPropertySource static void properties(DynamicPropertyRegistry p) {
        p.add("identity.gateway.service-token", () -> SERVICE);
        p.add("identity.gateway.monitoring-token", () -> MONITORING);
        p.add("identity.gateway.incident-token", () -> INCIDENT);
    }
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired JsonMapper json;
    record Auth(String token, UUID user) { @Override public String toString() { return "Auth[redacted]"; } }
    HttpResponse<String> call(String path, String body, String... headers) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        if (headers.length > 0) builder.headers(headers);
        try (var client = HttpClient.newHttpClient()) { return client.send(builder.build(), HttpResponse.BodyHandlers.ofString()); }
    }
    Auth login(String... headers) throws Exception {
        String email = "gateway-" + UUID.randomUUID() + "@example.test";
        String body = json.writeValueAsString(Map.of("name", "Gateway test", "email", email, "password", "secure-gateway-test-passphrase"));
        var registered = call("/api/v1/auth/register", body); assertThat(registered.statusCode()).isEqualTo(201);
        var response = call("/api/v1/auth/login", body, headers); assertThat(response.statusCode()).isEqualTo(200);
        var parsed = json.readTree(response.body());
        return new Auth(parsed.get("accessToken").asString(), UUID.fromString(parsed.get("user").get("id").asString()));
    }
    @Test void requiresBothServiceCredentialAndLiveBearerSession() throws Exception {
        Auth auth = login();
        assertThat(call(PATH, "{}", "Authorization", "Bearer " + auth.token()).statusCode()).isEqualTo(403);
        assertThat(call(PATH, "{}", "X-OpsPilot-Service-Credential", "wrong", "Authorization", "Bearer " + auth.token()).statusCode()).isEqualTo(403);
        assertThat(call(PATH, "{}", "X-OpsPilot-Service-Credential", SERVICE).statusCode()).isEqualTo(401);
        var response = call(PATH, "{}", "X-OpsPilot-Service-Credential", SERVICE, "Authorization", "Bearer " + auth.token());
        assertThat(response.statusCode()).isEqualTo(204); assertThat(response.body()).isEmpty();
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
    }
    @Test void rejectsRevokedSessionAndInactiveUserImmediately() throws Exception {
        Auth auth = login(); jdbc.update("UPDATE sessions SET revoked_at = now() WHERE user_id = ?", auth.user());
        assertThat(call(PATH, "{}", "X-OpsPilot-Service-Credential", SERVICE, "Authorization", "Bearer " + auth.token()).statusCode()).isEqualTo(401);
        auth = login(); jdbc.update("UPDATE users SET is_active = false WHERE id = ?", auth.user());
        assertThat(call(PATH, "{}", "X-OpsPilot-Service-Credential", SERVICE, "Authorization", "Bearer " + auth.token()).statusCode()).isEqualTo(401);
    }
    @Test void rejectsStaleOrganizationContextUsingExistingDatabaseChecks() throws Exception {
        Auth auth = login();
        var created = call("/api/v1/organizations", "{\"name\":\"Gateway tenant\",\"slug\":\"gateway-" + UUID.randomUUID() + "\"}", "Authorization", "Bearer " + auth.token());
        assertThat(created.statusCode()).isEqualTo(201); String org = json.readTree(created.body()).get("id").asString();
        var activated = call("/api/v1/organizations/" + org + "/activate", "{}", "Authorization", "Bearer " + auth.token());
        assertThat(activated.statusCode()).isEqualTo(200);
        assertThat(call(PATH, "{}", "X-OpsPilot-Service-Credential", SERVICE, "Authorization", "Bearer " + auth.token()).statusCode()).isEqualTo(401);
        String tenantJwt = json.readTree(activated.body()).get("accessToken").asString();
        assertThat(call(PATH, "{}", "X-OpsPilot-Service-Credential", SERVICE, "Authorization", "Bearer " + tenantJwt).statusCode()).isEqualTo(204);
        jdbc.update("UPDATE memberships SET role = 'ADMIN' WHERE user_id = ?", auth.user());
        assertThat(call(PATH, "{}", "X-OpsPilot-Service-Credential", SERVICE, "Authorization", "Bearer " + tenantJwt).statusCode()).isEqualTo(401);
    }
    @Test void onlyAuthenticatedGatewayCanSupplyClientIpMetadata() throws Exception {
        Auth direct = login("X-OpsPilot-Client-IP", "8.8.8.8");
        assertThat(jdbc.queryForObject("SELECT host(ip_address) FROM sessions WHERE user_id = ?", String.class, direct.user())).isEqualTo("127.0.0.1");
        Auth gateway = login("X-OpsPilot-Service-Credential", SERVICE, "X-OpsPilot-Client-IP", "192.0.2.10");
        assertThat(jdbc.queryForObject("SELECT host(ip_address) FROM sessions WHERE user_id = ?", String.class, gateway.user())).isEqualTo("192.0.2.10");
        assertThat(call(PATH, "{}", "X-OpsPilot-Service-Credential", SERVICE, "X-OpsPilot-Client-IP", "evil.example", "Authorization", "Bearer " + gateway.token()).statusCode()).isEqualTo(400);
    }

    @Test void monitoringCredentialIsRestrictedToBearerSessionValidation() throws Exception {
        Auth auth = login();
        String credential = "X-OpsPilot-Service-Credential";
        String bearer = "Bearer " + auth.token();
        assertThat(call(PATH, "{}", credential, MONITORING).statusCode()).isEqualTo(401);
        assertThat(call(PATH, "{}", credential, MONITORING, "Authorization", bearer,
                "X-OpsPilot-Client-IP", "ignored.invalid").statusCode()).isEqualTo(204);
        assertThat(call("/api/v1/auth/logout-all", "{}", credential, MONITORING,
                "Authorization", bearer).statusCode()).isEqualTo(403);
        jdbc.update("UPDATE sessions SET revoked_at = now() WHERE user_id = ?", auth.user());
        assertThat(call(PATH, "{}", credential, MONITORING, "Authorization", bearer).statusCode()).isEqualTo(401);
    }

    @Test void incidentCredentialChecksOneActiveWorkspaceAssignee() throws Exception {
        Auth auth = login();
        String credential = "X-OpsPilot-Service-Credential";
        String path = "/internal/v1/identity/incident-assignees/validate?userId=";
        var created = call("/api/v1/organizations", json.writeValueAsString(Map.of(
                "name", "Incident tenant", "slug", "incident-" + UUID.randomUUID())),
                "Authorization", "Bearer " + auth.token());
        String org = json.readTree(created.body()).get("id").asString();
        var activated = call("/api/v1/organizations/" + org + "/activate", "{}", "Authorization", "Bearer " + auth.token());
        String bearer = "Bearer " + json.readTree(activated.body()).get("accessToken").asString();
        assertThat(call(PATH, "{}", credential, INCIDENT, "Authorization", bearer).statusCode()).isEqualTo(204);
        for (String other : List.of(SERVICE, MONITORING)) {
            assertThat(call(path + auth.user(), "{}", credential, other, "Authorization", bearer).statusCode()).isEqualTo(403);
        }
        assertThat(call(path + auth.user(), "{}", credential, INCIDENT).statusCode()).isEqualTo(401);
        assertThat(call(path + auth.user(), "{}", credential, INCIDENT, "Authorization", bearer).statusCode()).isEqualTo(204);
        Auth target = login();
        String lookup = path + target.user();
        assertThat(call(lookup, "{}", credential, INCIDENT, "Authorization", bearer).statusCode()).isEqualTo(422);
        jdbc.update("insert into memberships(id,organization_id,user_id,role) values (?,?,?,'VIEWER')",
                UUID.randomUUID(), UUID.fromString(org), target.user());
        assertThat(call(lookup, "{}", credential, INCIDENT, "Authorization", bearer).statusCode()).isEqualTo(422);
        jdbc.update("update memberships set role='ENGINEER' where user_id=?", target.user());
        assertThat(call(lookup, "{}", credential, INCIDENT, "Authorization", bearer).statusCode()).isEqualTo(204);
        jdbc.update("update users set is_active=false where id=?", target.user());
        assertThat(call(lookup, "{}", credential, INCIDENT, "Authorization", bearer).statusCode()).isEqualTo(422);
    }
}
