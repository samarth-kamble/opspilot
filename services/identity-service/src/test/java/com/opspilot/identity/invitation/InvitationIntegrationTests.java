package com.opspilot.identity.invitation;

import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import com.opspilot.identity.auth.token.OpaqueTokens;
import com.opspilot.identity.config.InvitationProperties;
import com.opspilot.identity.exception.InvitationException;
import com.opspilot.identity.invitation.dto.InvitationTokenRequest;
import com.opspilot.identity.invitation.repository.InvitationRepository;
import com.opspilot.identity.invitation.service.*;
import com.opspilot.identity.support.PostgresIntegrationTest;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.*;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@Import(InvitationIntegrationTests.DeliveryConfiguration.class)
class InvitationIntegrationTests extends PostgresIntegrationTest {
    @LocalServerPort int port;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired CapturingDelivery delivery;
    @Autowired InvitationProperties properties;
    @MockitoSpyBean InvitationRepository invitations;
    @MockitoSpyBean StringRedisTemplate redis;
    private static final String ROOT = "/api/v1/organizations";
    private record Auth(UUID user, String email, String bearer) {
        @Override public String toString() { return "Auth[redacted]"; }
    }
    static class CapturingDelivery implements InvitationDelivery {
        final Map<UUID, String> tokens = new ConcurrentHashMap<>();
        volatile boolean fail;
        @Override public void deliver(UUID id, String email, String org, String token, Instant expiry) {
            if (fail) throw new InvitationException(HttpStatus.SERVICE_UNAVAILABLE, "Test delivery unavailable.");
            tokens.put(id, token);
        }
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class DeliveryConfiguration {
        @Bean @Primary CapturingDelivery testInvitationDelivery() { return new CapturingDelivery(); }
    }
    @DynamicPropertySource static void limits(DynamicPropertyRegistry registry) {
        registry.add("identity.invitations.user-limit", () -> 4);
        registry.add("identity.invitations.organization-limit", () -> 6);
    }
    @BeforeEach void resetDisposableState() {
        delivery.fail = false; delivery.tokens.clear();
        try (var connection = redis.getConnectionFactory().getConnection()) { connection.serverCommands().flushDb(); }
    }

    @Test void creationNormalizesEmailStoresOnlyHashAndReturnsSafeMetadata() throws Exception {
        Auth owner = login(false); UUID org = organization(owner);
        var response = create(owner, org, "  New.Member@EXAMPLE.test ", "ENGINEER");
        assertStatus(response, 201);
        UUID id = id(response); String raw = delivery.tokens.get(id);
        assertThat(Base64.getUrlDecoder().decode(raw)).hasSize(32);
        assertThat(tree(response).get("email").asString()).isEqualTo("new.member@example.test");
        assertThat(tree(response).get("status").asString()).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT token_hash FROM invitations WHERE id=?", String.class, id)).isEqualTo(OpaqueTokens.hash(raw));
        assertThat(response.body()).doesNotContain(raw, "tokenHash", "token_hash", "token");
        Instant expiry = Instant.parse(tree(response).get("expiresAt").asString());
        assertThat(Duration.between(Instant.now(), expiry).toHours()).isBetween(47L, 48L);
        var request = new InvitationTokenRequest(raw);
        assertThat(request.toString()).doesNotContain(raw);
        assertThat(json.writeValueAsString(request)).doesNotContain(raw, "token");
    }

    @Test void ownerCanInviteAllAllowedRolesButNeverOwner() throws Exception {
        Auth owner = login(false); UUID org = organization(owner);
        for (String role : List.of("ADMIN", "ENGINEER", "VIEWER"))
            assertStatus(create(owner, org, email(), role), 201);
        assertStatus(create(owner, org, email(), "OWNER"), 400);
    }

    @Test void administratorCannotCreateListResendOrRevokeAdminInvitations() throws Exception {
        Auth owner = login(false), admin = login(false); UUID org = organization(owner); seed(admin, org, "ADMIN");
        UUID adminInvite = id(create(owner, org, email(), "ADMIN"));
        assertStatus(create(admin, org, email(), "ADMIN"), 403);
        assertStatus(create(admin, org, email(), "ENGINEER"), 201);
        assertStatus(create(admin, org, email(), "VIEWER"), 201);
        var listed = call("GET", path(org) + "?size=100", admin.bearer(), null); assertStatus(listed, 200);
        assertThat(tree(listed).get("items").size()).isEqualTo(2);
        assertStatus(call("POST", path(org) + "/" + adminInvite + "/resend", admin.bearer(), null), 403);
        assertStatus(call("DELETE", path(org) + "/" + adminInvite, admin.bearer(), null), 403);
    }

    @Test void lowerRolesAndForeignTenantsCannotManageInvitations() throws Exception {
        Auth owner = login(false), member = login(false), outsider = login(false); UUID org = organization(owner);
        UUID invitation = id(create(owner, org, email(), "VIEWER"));
        UUID memberId = seed(member, org, "ENGINEER");
        for (String role : List.of("ENGINEER", "VIEWER")) {
            jdbc.update("UPDATE memberships SET role=? WHERE id=?", role, memberId);
            assertStatus(create(member, org, email(), "VIEWER"), 403);
            assertStatus(call("GET", path(org), member.bearer(), null), 403);
            assertStatus(call("POST", path(org) + "/" + invitation + "/resend", member.bearer(), null), 403);
            assertStatus(call("DELETE", path(org) + "/" + invitation, member.bearer(), null), 403);
        }
        assertStatus(create(outsider, org, email(), "VIEWER"), 404);
        assertStatus(call("GET", path(org), outsider.bearer(), null), 404);
        UUID otherOrg = organization(outsider);
        assertStatus(call("DELETE", path(otherOrg) + "/" + invitation, outsider.bearer(), null), 404);
        assertStatus(call("POST", path(otherOrg) + "/" + invitation + "/resend", outsider.bearer(), null), 404);
    }

    @Test void existingMembersAndDuplicatePendingInvitationsAreRejected() throws Exception {
        Auth owner = login(false), member = login(false); UUID org = organization(owner); seed(member, org, "VIEWER");
        assertStatus(create(owner, org, member.email(), "ENGINEER"), 409);
        String email = email(); assertStatus(create(owner, org, email, "VIEWER"), 201);
        assertStatus(create(owner, org, email.toUpperCase(Locale.ROOT), "ENGINEER"), 409);
        assertThat(countPending(org, email)).isEqualTo(1);
    }

    @Test void concurrentCreationProducesOnlyOnePendingInvitationAndDelivery() throws Exception {
        Auth owner = login(false); UUID org = organization(owner); String email = email();
        assertThat(race(() -> create(owner, org, email, "ENGINEER"), () -> create(owner, org, email, "VIEWER")))
                .containsExactlyInAnyOrder(201, 409);
        assertThat(countPending(org, email)).isEqualTo(1);
        assertThat(delivery.tokens).hasSize(1);
    }

    @Test void expiredPendingInvitationDoesNotBlockReplacement() throws Exception {
        Auth owner = login(false), recipient = login(true); UUID org = organization(owner);
        UUID first = id(create(owner, org, recipient.email(), "VIEWER")); expire(first);
        var listed = call("GET", path(org), owner.bearer(), null);
        assertThat(tree(listed).get("items").get(0).get("status").asString()).isEqualTo("EXPIRED");
        var replacement = create(owner, org, recipient.email(), "ENGINEER"); assertStatus(replacement, 201);
        assertThat(status(first)).isEqualTo("EXPIRED");
        assertThat(id(replacement)).isNotEqualTo(first);
        assertThat(countPending(org, recipient.email())).isEqualTo(1);
        assertStatus(consume("accept", recipient, delivery.tokens.get(first)), 409);
        assertStatus(call("POST", path(org) + "/" + first + "/resend", owner.bearer(), null), 409);
    }

    @Test void expiredTokenFailsAndExpirationStateIsCommitted() throws Exception {
        Auth owner = login(false), recipient = login(true); UUID org = organization(owner);
        UUID invitation = id(create(owner, org, recipient.email(), "VIEWER")); expire(invitation);
        assertStatus(consume("accept", recipient, delivery.tokens.get(invitation)), 400);
        assertThat(status(invitation)).isEqualTo("EXPIRED");
        assertThat(membershipCount(recipient, org)).isZero();
    }

    @Test void resendingAtomicallyReplacesTokenAndExtendsInvitationDeadline() throws Exception {
        Auth owner = login(false), recipient = login(true); UUID org = organization(owner);
        UUID invitation = id(create(owner, org, recipient.email(), "ADMIN"));
        String old = delivery.tokens.get(invitation); expire(invitation);
        var response = call("POST", path(org) + "/" + invitation + "/resend", owner.bearer(), null); assertStatus(response, 200);
        String replacement = delivery.tokens.get(invitation);
        assertThat(replacement).isNotEqualTo(old);
        assertThat(jdbc.queryForObject("SELECT token_hash FROM invitations WHERE id=?", String.class, invitation)).isEqualTo(OpaqueTokens.hash(replacement));
        assertStatus(consume("accept", recipient, old), 400);
        assertStatus(consume("accept", recipient, replacement), 200);
    }

    @Test void verifiedRecipientAcceptsOnceWithoutChangingSessionOrganization() throws Exception {
        Auth owner = login(false), recipient = login(true); UUID org = organization(owner);
        UUID invitation = id(create(owner, org, recipient.email(), "ENGINEER"));
        var response = consume("accept", recipient, delivery.tokens.get(invitation)); assertStatus(response, 200);
        assertThat(tree(response).get("organizationId").asString()).isEqualTo(org.toString());
        assertThat(tree(response).get("role").asString()).isEqualTo("ENGINEER");
        assertThat(status(invitation)).isEqualTo("ACCEPTED");
        assertThat(jdbc.queryForObject("SELECT accepted_at IS NOT NULL FROM invitations WHERE id=?", Boolean.class, invitation)).isTrue();
        assertThat(jdbc.queryForObject("SELECT role FROM memberships WHERE organization_id=? AND user_id=?", String.class, org, recipient.user())).isEqualTo("ENGINEER");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE user_id=? AND active_organization_id IS NOT NULL", Integer.class, recipient.user())).isZero();
        assertStatus(call("GET", ROOT + "/" + org, recipient.bearer(), null), 200);
        assertStatus(consume("accept", recipient, delivery.tokens.get(invitation)), 409);
        assertThat(membershipCount(recipient, org)).isEqualTo(1);
    }

    @Test void matchingRegisteredEmailWithoutVerificationIsInsufficient() throws Exception {
        Auth owner = login(false), recipient = login(false); UUID org = organization(owner);
        UUID invitation = id(create(owner, org, recipient.email(), "VIEWER"));
        assertStatus(consume("accept", recipient, delivery.tokens.get(invitation)), 403);
        assertStatus(consume("reject", recipient, delivery.tokens.get(invitation)), 403);
        assertThat(status(invitation)).isEqualTo("PENDING");
        assertThat(membershipCount(recipient, org)).isZero();
    }

    @Test void mismatchedEmailAndInvalidTokensCannotConsumeInvitation() throws Exception {
        Auth owner = login(false), recipient = login(true), other = login(true); UUID org = organization(owner);
        UUID invitation = id(create(owner, org, recipient.email(), "VIEWER"));
        assertStatus(consume("accept", other, delivery.tokens.get(invitation)), 403);
        assertStatus(consume("reject", other, delivery.tokens.get(invitation)), 403);
        assertStatus(consume("accept", recipient, new OpaqueTokens().generate()), 400);
        assertStatus(consume("accept", recipient, "invalid"), 400);
        assertThat(status(invitation)).isEqualTo("PENDING");
    }

    @Test void rejectionAndRevocationConsumePendingInvitations() throws Exception {
        Auth owner = login(false), recipient = login(true); UUID org = organization(owner);
        UUID rejected = id(create(owner, org, recipient.email(), "VIEWER"));
        assertStatus(consume("reject", recipient, delivery.tokens.get(rejected)), 204);
        assertThat(status(rejected)).isEqualTo("REJECTED");
        assertStatus(consume("accept", recipient, delivery.tokens.get(rejected)), 409);
        UUID revoked = id(create(owner, org, recipient.email(), "ENGINEER"));
        assertStatus(call("DELETE", path(org) + "/" + revoked, owner.bearer(), null), 204);
        assertStatus(call("DELETE", path(org) + "/" + revoked, owner.bearer(), null), 204);
        assertThat(status(revoked)).isEqualTo("REVOKED");
        assertStatus(consume("accept", recipient, delivery.tokens.get(revoked)), 409);
        assertStatus(call("POST", path(org) + "/" + revoked + "/resend", owner.bearer(), null), 409);
    }

    @Test void inviterDemotionRemovalAndInactivityAreRevalidated() throws Exception {
        Auth owner = login(false), inviter = login(false), recipient = login(true); UUID org = organization(owner);
        UUID inviterMembership = seed(inviter, org, "ADMIN");
        UUID invitation = id(create(inviter, org, recipient.email(), "ENGINEER"));
        jdbc.update("UPDATE memberships SET role='VIEWER' WHERE id=?", inviterMembership);
        assertStatus(consume("accept", recipient, delivery.tokens.get(invitation)), 403);
        assertStatus(call("POST", path(org) + "/" + invitation + "/resend", owner.bearer(), null), 403);
        jdbc.update("UPDATE memberships SET role='ADMIN' WHERE id=?", inviterMembership);
        jdbc.update("UPDATE users SET is_active=false WHERE id=?", inviter.user());
        assertStatus(consume("accept", recipient, delivery.tokens.get(invitation)), 403);
        jdbc.update("UPDATE users SET is_active=true WHERE id=?", inviter.user());
        jdbc.update("DELETE FROM memberships WHERE id=?", inviterMembership);
        assertStatus(consume("accept", recipient, delivery.tokens.get(invitation)), 403);
        assertThat(membershipCount(recipient, org)).isZero();
    }

    @Test void ownerToAdminChangeInvalidatesPriorAdminInvitation() throws Exception {
        Auth owner = login(false), recipient = login(true); UUID org = organization(owner);
        UUID invitation = id(create(owner, org, recipient.email(), "ADMIN"));
        jdbc.update("UPDATE memberships SET role='ADMIN' WHERE user_id=? AND organization_id=?", owner.user(), org);
        assertStatus(consume("accept", recipient, delivery.tokens.get(invitation)), 403);
        assertStatus(call("POST", path(org) + "/" + invitation + "/resend", owner.bearer(), null), 403);
    }

    @Test void concurrentAcceptanceCreatesExactlyOneMembership() throws Exception {
        Auth owner = login(false), recipient = login(true); UUID org = organization(owner);
        UUID invitation = id(create(owner, org, recipient.email(), "VIEWER")); String token = delivery.tokens.get(invitation);
        assertThat(race(() -> consume("accept", recipient, token), () -> consume("accept", recipient, token))).containsExactlyInAnyOrder(200, 409);
        assertThat(membershipCount(recipient, org)).isEqualTo(1);
        assertThat(status(invitation)).isEqualTo("ACCEPTED");
    }

    @Test void concurrentResendAndAcceptanceCannotAcceptAnInvalidatedToken() throws Exception {
        Auth owner = login(false), recipient = login(true); UUID org = organization(owner);
        UUID invitation = id(create(owner, org, recipient.email(), "VIEWER")); String old = delivery.tokens.get(invitation);
        int[] results = race(() -> call("POST", path(org) + "/" + invitation + "/resend", owner.bearer(), null), () -> consume("accept", recipient, old));
        assertThat(results).satisfiesAnyOf(values -> assertThat(values).containsExactly(200, 400), values -> assertThat(values).containsExactly(409, 200));
        assertThat(membershipCount(recipient, org)).isBetween(0, 1);
    }

    @Test void acceptanceWriteFailureRollsBackMembershipAndInvitationState() throws Exception {
        Auth owner = login(false), recipient = login(true); UUID org = organization(owner);
        UUID invitation = id(create(owner, org, recipient.email(), "VIEWER"));
        doThrow(new IllegalStateException("simulated invitation write failure")).when(invitations).saveAndFlush(any());
        try { assertStatus(consume("accept", recipient, delivery.tokens.get(invitation)), 500); }
        finally { reset(invitations); }
        assertThat(status(invitation)).isEqualTo("PENDING");
        assertThat(membershipCount(recipient, org)).isZero();
        assertStatus(consume("accept", recipient, delivery.tokens.get(invitation)), 200);
    }

    @Test void deliveryFailureRollsBackCreationAndResendTokenReplacement() throws Exception {
        Auth owner = login(false), recipient = login(true); UUID org = organization(owner);
        delivery.fail = true;
        assertStatus(create(owner, org, recipient.email(), "VIEWER"), 503);
        assertThat(countPending(org, recipient.email())).isZero();
        delivery.fail = false;
        UUID invitation = id(create(owner, org, recipient.email(), "VIEWER")); String old = delivery.tokens.get(invitation);
        delivery.fail = true;
        assertStatus(call("POST", path(org) + "/" + invitation + "/resend", owner.bearer(), null), 503);
        assertThat(jdbc.queryForObject("SELECT token_hash FROM invitations WHERE id=?", String.class, invitation)).isEqualTo(OpaqueTokens.hash(old));
        assertStatus(consume("accept", recipient, old), 200);
    }

    @Test void inactiveOrganizationsAndInactiveRecipientsCannotOnboard() throws Exception {
        Auth owner = login(false), recipient = login(true); UUID org = organization(owner);
        UUID invitation = id(create(owner, org, recipient.email(), "VIEWER"));
        jdbc.update("UPDATE users SET is_active=false WHERE id=?", recipient.user());
        assertStatus(consume("accept", recipient, delivery.tokens.get(invitation)), 401);
        jdbc.update("UPDATE users SET is_active=true WHERE id=?", recipient.user());
        assertStatus(call("DELETE", ROOT + "/" + org, owner.bearer(), null), 204);
        assertStatus(create(owner, org, email(), "VIEWER"), 404);
        assertStatus(call("GET", path(org), owner.bearer(), null), 404);
        assertStatus(call("POST", path(org) + "/" + invitation + "/resend", owner.bearer(), null), 404);
        assertStatus(consume("accept", recipient, delivery.tokens.get(invitation)), 404);
    }

    @Test void listingIsBoundedStableAndRequiresAuthentication() throws Exception {
        Auth owner = login(false); UUID org = organization(owner);
        for (int i = 0; i < 3; i++) assertStatus(create(owner, org, email(), "VIEWER"), 201);
        var first = call("GET", path(org) + "?page=0&size=2", owner.bearer(), null); assertStatus(first, 200);
        var second = call("GET", path(org) + "?page=1&size=2", owner.bearer(), null); assertStatus(second, 200);
        assertThat(tree(first).get("items").size()).isEqualTo(2); assertThat(tree(first).get("hasNext").asBoolean()).isTrue();
        assertThat(tree(second).get("items").size()).isEqualTo(1); assertThat(tree(second).get("hasNext").asBoolean()).isFalse();
        assertThat(tree(first).get("items").get(0).get("id").asString()).isNotEqualTo(tree(second).get("items").get(0).get("id").asString());
        for (String query : List.of("?size=101", "?size=0", "?page=-1", "?page=1000001"))
            assertStatus(call("GET", path(org) + query, owner.bearer(), null), 400);
        assertStatus(call("GET", path(org), null, null), 401);
        assertStatus(call("POST", "/api/v1/invitations/accept", null, Map.of("token", new OpaqueTokens().generate())), 401);
        assertStatus(call("POST", path(org), null, Map.of("email", email(), "role", "VIEWER")), 401);
    }

    @Test void creationAndResendShareAtomicUserLimitsAndReturnRetryAfter() throws Exception {
        Auth owner = login(false); UUID org = organization(owner);
        UUID invitation = id(create(owner, org, email(), "VIEWER"));
        for (int i = 1; i < properties.userLimit(); i++)
            assertStatus(call("POST", path(org) + "/" + invitation + "/resend", owner.bearer(), null), 200);
        String before = delivery.tokens.get(invitation);
        var limited = create(owner, org, email(), "VIEWER"); assertStatus(limited, 429);
        assertThat(Long.parseLong(limited.headers().firstValue("retry-after").orElseThrow())).isPositive();
        assertStatus(call("POST", path(org) + "/" + invitation + "/resend", owner.bearer(), null), 429);
        assertThat(delivery.tokens.get(invitation)).isEqualTo(before);
        String key = "opspilot:identity:invitation:user:" + OpaqueTokens.hash(owner.user().toString());
        assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(1L, properties.rateWindow().toMillis());
        redis.expire(key, Duration.ofMillis(1));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (Boolean.TRUE.equals(redis.hasKey(key)) && System.nanoTime() < deadline) Thread.sleep(10);
        // The shared org counter remains within its independent limit after expiration.
        assertStatus(call("POST", path(org) + "/" + invitation + "/resend", owner.bearer(), null), 429);
        redis.delete("opspilot:identity:invitation:organization:" + OpaqueTokens.hash(org.toString()));
        assertStatus(call("POST", path(org) + "/" + invitation + "/resend", owner.bearer(), null), 200);
    }

    @Test void redisFailureFailsClosedWithoutWritingOrDelivering() throws Exception {
        Auth owner = login(false); UUID org = organization(owner);
        doThrow(new DataAccessResourceFailureException("simulated Redis failure"))
                .when(redis).execute(any(RedisScript.class), anyList(), any(Object[].class));
        try { assertStatus(create(owner, org, email(), "VIEWER"), 503); }
        finally { reset(redis); }
        assertThat(delivery.tokens).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invitations WHERE organization_id=?", Integer.class, org)).isZero();
    }

    @Test void databaseConstraintsProtectHashesRolesStatusesAndPendingUniqueness() throws Exception {
        Auth owner = login(false); UUID org = organization(owner);
        UUID invitation = id(create(owner, org, email(), "VIEWER"));
        for (String assignment : List.of("role='OWNER'", "status='UNKNOWN'", "email='Mixed@EXAMPLE.test'", "token_hash='plaintext'", "status='ACCEPTED'", "accepted_at=now()", "organization_id='" + UUID.randomUUID() + "'", "inviter_id='" + UUID.randomUUID() + "'"))
            assertThatThrownBy(() -> jdbc.update("UPDATE invitations SET " + assignment + " WHERE id=?", invitation))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO invitations(id,organization_id,inviter_id,email,role,token_hash,expires_at) SELECT ?,organization_id,inviter_id,email,role,?,expires_at FROM invitations WHERE id=?", UUID.randomUUID(), OpaqueTokens.hash(UUID.randomUUID().toString()), invitation))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    private Auth login(boolean verified) throws Exception {
        String email = email(), password = "invitation-test-passphrase";
        var registered = call("POST", "/api/v1/auth/register", null, Map.of("name", "Member", "email", email, "password", password)); assertStatus(registered, 201);
        UUID user = id(registered);
        if (verified) jdbc.update("UPDATE users SET email_verified=true WHERE id=?", user);
        var response = call("POST", "/api/v1/auth/login", null, Map.of("email", email, "password", password)); assertStatus(response, 200);
        return new Auth(user, email, tree(response).get("accessToken").asString());
    }
    private UUID organization(Auth auth) throws Exception {
        var response = call("POST", ROOT, auth.bearer(), Map.of("name", "Team", "slug", "team-" + UUID.randomUUID())); assertStatus(response, 201); return id(response);
    }
    private UUID seed(Auth auth, UUID org, String role) {
        UUID id = UUID.randomUUID(); jdbc.update("INSERT INTO memberships(id,user_id,organization_id,role) VALUES (?,?,?,?)", id, auth.user(), org, role); return id;
    }
    private String email() { return UUID.randomUUID() + "@example.test"; }
    private String path(UUID org) { return ROOT + "/" + org + "/invitations"; }
    private HttpResponse<String> create(Auth auth, UUID org, String email, String role) throws Exception { return call("POST", path(org), auth.bearer(), Map.of("email", email, "role", role)); }
    private HttpResponse<String> consume(String action, Auth auth, String token) throws Exception { return call("POST", "/api/v1/invitations/" + action, auth.bearer(), Map.of("token", token)); }
    private void expire(UUID invitation) { jdbc.update("UPDATE invitations SET created_at=now()-interval '3 days', expires_at=now()-interval '1 hour' WHERE id=?", invitation); }
    private String status(UUID invitation) { return jdbc.queryForObject("SELECT status FROM invitations WHERE id=?", String.class, invitation); }
    private int countPending(UUID org, String email) { return jdbc.queryForObject("SELECT count(*) FROM invitations WHERE organization_id=? AND email=? AND status='PENDING'", Integer.class, org, email); }
    private int membershipCount(Auth auth, UUID org) { return jdbc.queryForObject("SELECT count(*) FROM memberships WHERE organization_id=? AND user_id=?", Integer.class, org, auth.user()); }
    private UUID id(HttpResponse<String> response) { return UUID.fromString(tree(response).get("id").asString()); }
    private JsonNode tree(HttpResponse<String> response) { return json.readTree(response.body()); }
    private HttpResponse<String> call(String method, String path, String bearer, Object body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(20));
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        if (body != null) request.header("Content-Type", "application/json");
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
        }
    }
    private void assertStatus(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as("HTTP status: %s", response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("cache-control").orElse("")).contains("no-store");
        if (status >= 400) assertThat(response.headers().firstValue("content-type").orElse("")).startsWith("application/problem+json");
    }
    private int[] race(Callable<HttpResponse<String>> a, Callable<HttpResponse<String>> b) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> { start.await(5, TimeUnit.SECONDS); return a.call(); });
            var second = executor.submit(() -> { start.await(5, TimeUnit.SECONDS); return b.call(); });
            return new int[]{first.get(25, TimeUnit.SECONDS).statusCode(), second.get(25, TimeUnit.SECONDS).statusCode()};
        }
    }
}
