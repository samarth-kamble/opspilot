package com.opspilot.identity.organization;

import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import com.opspilot.identity.auth.token.AccessTokens;
import com.opspilot.identity.membership.enums.MembershipRole;
import com.opspilot.identity.organization.repository.OrganizationRepository;
import com.opspilot.identity.membership.repository.MembershipRepository;
import com.opspilot.identity.organization.service.OrganizationContext;
import com.opspilot.identity.organization.service.OrganizationContextService;
import com.opspilot.identity.support.PostgresIntegrationTest;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OrganizationIntegrationTests extends PostgresIntegrationTest {
    @LocalServerPort int port;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtDecoder decoder;
    @Autowired JwtEncoder encoder;
    @Autowired StringRedisTemplate redis;
    @MockitoSpyBean OrganizationRepository organizations;
    @MockitoSpyBean MembershipRepository memberships;
    @MockitoSpyBean AccessTokens access;
    @MockitoSpyBean OrganizationContextService contexts;
    private static final String ROOT = "/api/v1/organizations";
    private record Auth(UUID user, UUID family, String bearer, String cookie) {
        @Override public String toString() { return "Auth[redacted]"; }
    }
    @BeforeEach void clearDisposableRedis() {
        try (var connection = redis.getConnectionFactory().getConnection()) { connection.serverCommands().flushDb(); }
    }

    @Test void creationNormalizesSlugAndAtomicallyCreatesOwner() throws Exception {
        Auth owner = login();
        String slug = "Team-" + UUID.randomUUID();
        var response = call("POST", ROOT, owner.bearer(), Map.of("name", " Team ", "slug", " " + slug + " ",
                "logo", "https://example.test/logo.svg", "metadata", Map.of("region", "eu")));
        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode body = tree(response);
        UUID org = id(response);
        assertThat(body.get("slug").asString()).isEqualTo(slug.toLowerCase(Locale.ROOT));
        assertThat(body.get("name").asString()).isEqualTo("Team");
        assertThat(body.get("role").asString()).isEqualTo("OWNER");
        assertThat(body.get("metadata").get("region").asString()).isEqualTo("eu");
        assertThat(jdbc.queryForObject("SELECT role FROM memberships WHERE user_id = ? AND organization_id = ?", String.class, owner.user(), org)).isEqualTo("OWNER");
        assertThat(response.headers().firstValue("location").orElseThrow()).endsWith(org.toString());
        assertThat(response.body()).doesNotContain("password", "token_hash", "credential");
    }

    @Test void membershipFailureRollsBackOrganizationCreation() throws Exception {
        Auth owner = login();
        String slug = slug();
        doThrow(new IllegalStateException("simulated membership write failure")).when(memberships).saveAndFlush(any());
        try {
            assertStatus(call("POST", ROOT, owner.bearer(), Map.of("name", "Atomic", "slug", slug)), 500);
        } finally { reset(memberships); }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM organizations WHERE slug = ?", Integer.class, slug)).isZero();
    }

    @Test void duplicateSlugsAndConcurrentCreationUseDatabaseUniqueness() throws Exception {
        Auth a = login(), b = login();
        String slug = slug();
        CyclicBarrier checked = new CyclicBarrier(2);
        doAnswer(invocation -> { checked.await(10, TimeUnit.SECONDS); return false; })
                .when(organizations).existsBySlugIgnoreCase(slug);
        try {
            assertThat(race(() -> call("POST", ROOT, a.bearer(), Map.of("name", "A", "slug", slug)),
                    () -> call("POST", ROOT, b.bearer(), Map.of("name", "B", "slug", slug))))
                    .containsExactlyInAnyOrder(201, 409);
        } finally { reset(organizations); }
        assertStatus(call("POST", ROOT, a.bearer(), Map.of("name", "Duplicate", "slug", slug.toUpperCase(Locale.ROOT))), 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM memberships m JOIN organizations o ON o.id=m.organization_id WHERE o.slug = ?", Integer.class, slug)).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO organizations(id,name,slug) VALUES (?, 'Mixed', ?)", UUID.randomUUID(), slug.toUpperCase(Locale.ROOT)))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test void listsOnlyAccessibleOrganizationsAndHidesForeignResources() throws Exception {
        Auth a = login(), b = login();
        UUID own = create(a), foreign = create(b);
        var list = call("GET", ROOT, a.bearer(), null);
        assertThat(tree(list).size()).isEqualTo(1);
        assertThat(tree(list).get(0).get("id").asString()).isEqualTo(own.toString());
        for (String method : List.of("GET", "PATCH", "DELETE"))
            assertStatus(call(method, ROOT + "/" + foreign, a.bearer(), method.equals("PATCH") ? Map.of("name", "Attack") : null), 404);
        assertStatus(call("GET", ROOT + "/" + foreign + "/members", a.bearer(), null), 404);
        assertStatus(call("POST", ROOT + "/" + foreign + "/activate", a.bearer(), null), 404);
        assertStatus(call("GET", ROOT, null, null), 401);
    }

    @Test void validatesOrganizationInputsAndBoundsMetadata() throws Exception {
        Auth a = login();
        for (Map<String, ?> request : List.of(Map.of("name", " ", "slug", slug()), Map.of("name", "A", "slug", "bad_slug"),
                Map.of("name", "A", "slug", slug(), "logo", "javascript:alert(1)"),
                Map.of("name", "A", "slug", slug(), "metadata", Map.of("huge", "x".repeat(1025))),
                Map.of("name", "A", "slug", slug(), "metadata", Map.of("a", Map.of("b", Map.of("c", Map.of("d", Map.of("e", "deep"))))))))
            assertStatus(call("POST", ROOT, a.bearer(), request), 400);
        UUID org = create(a);
        assertStatus(call("PATCH", ROOT + "/" + org, a.bearer(), Map.of()), 400);
        assertStatus(call("PATCH", ROOT + "/" + org, a.bearer(), Map.of("name", " ")), 400);
        assertStatus(call("PATCH", ROOT + "/" + org, a.bearer(), Map.of("metadata", Map.of(), "logo", "")), 200);
    }

    @Test void activationIssuesTrustedClaimsAndPreservesFamilyAndAbsoluteExpiry() throws Exception {
        Auth a = login(); UUID first = create(a), second = create(a);
        Instant deadline = expiry(a);
        String selected = activate(a, first);
        var jwt = decoder.decode(selected);
        assertThat(jwt.getClaimAsString("org_id")).isEqualTo(first.toString());
        assertThat(jwt.getClaimAsString("role")).isEqualTo("OWNER");
        assertThat(jwt.getClaimAsString("sid")).isEqualTo(a.family().toString());
        assertStatus(call("GET", ROOT, a.bearer(), null), 401);
        var switched = call("POST", ROOT + "/" + second + "/activate", selected, null);
        assertThat(switched.statusCode()).isEqualTo(200);
        assertThat(switched.headers().firstValue("cache-control").orElseThrow()).contains("no-store");
        assertThat(switched.headers().allValues("set-cookie")).isEmpty();
        assertStatus(call("GET", ROOT, selected, null), 401);
        assertThat(expiry(a)).isEqualTo(deadline);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE family_id = ?", Integer.class, a.family())).isEqualTo(1);
        var refreshed = refresh(a.cookie());
        assertThat(refreshed.statusCode()).isEqualTo(200);
        assertThat(decoder.decode(token(refreshed)).getClaimAsString("org_id")).isEqualTo(second.toString());
        assertThat(expiry(a)).isEqualTo(deadline);
    }

    @Test void allRolesReadButOnlyAdministratorsUpdateAndOnlyOwnerDeactivates() throws Exception {
        Auth owner = login(); UUID org = create(owner);
        for (MembershipRole role : MembershipRole.values()) {
            Auth member = login(); seed(member, org, role);
            assertStatus(call("GET", ROOT + "/" + org, member.bearer(), null), 200);
            assertStatus(call("GET", ROOT + "/" + org + "/members", member.bearer(), null), 200);
            assertStatus(call("PATCH", ROOT + "/" + org, member.bearer(), Map.of("name", role.name())),
                    role == MembershipRole.OWNER || role == MembershipRole.ADMIN ? 200 : 403);
            if (role != MembershipRole.OWNER)
                assertStatus(call("DELETE", ROOT + "/" + org, member.bearer(), null), 403);
        }
        assertStatus(call("DELETE", ROOT + "/" + org, owner.bearer(), null), 204);
    }

    @Test void administratorsCannotEscalateOrManageOwnersAndAdministrators() throws Exception {
        Auth owner = login(), admin = login(), engineer = login(), viewer = login();
        UUID org = create(owner), ownerId = membership(owner, org);
        UUID adminId = seed(admin, org, MembershipRole.ADMIN), engineerId = seed(engineer, org, MembershipRole.ENGINEER);
        seed(viewer, org, MembershipRole.VIEWER);
        for (UUID id : List.of(ownerId, adminId)) {
            assertStatus(change(admin, org, id, "VIEWER"), 403);
            assertStatus(call("DELETE", memberPath(org, id), admin.bearer(), null), 403);
        }
        for (String role : List.of("ADMIN", "OWNER")) assertStatus(change(admin, org, engineerId, role), 403);
        assertStatus(change(admin, org, engineerId, "VIEWER"), 200);
        assertStatus(change(viewer, org, engineerId, "ENGINEER"), 403);
        assertStatus(change(engineer, org, engineerId, "ADMIN"), 403);
        assertStatus(change(owner, org, engineerId, "ADMIN"), 200);
        assertStatus(change(owner, org, engineerId, "OWNER"), 403);
        assertStatus(call("POST", ROOT + "/" + org + "/transfer-ownership", admin.bearer(), Map.of("memberId", engineerId)), 403);
        assertStatus(call("POST", ROOT + "/" + org + "/members", owner.bearer(), Map.of("userId", viewer.user(), "role", "OWNER")), 403);
    }

    @Test void pathMembershipChecksRejectForeignIdsAndCrossTenantPrivileges() throws Exception {
        Auth owner = login(), other = login(); UUID a = create(owner), b = create(other);
        UUID otherId = membership(other, b);
        seed(owner, b, MembershipRole.VIEWER);
        String token = activate(owner, a);
        assertStatus(call("PATCH", ROOT + "/" + b, token, Map.of("name", "Forbidden")), 403);
        assertStatus(call("PATCH", memberPath(a, otherId), token, Map.of("role", "VIEWER")), 404);
        assertStatus(call("DELETE", memberPath(a, otherId), token, null), 404);
        assertStatus(call("POST", ROOT + "/" + a + "/transfer-ownership", token, Map.of("memberId", otherId)), 404);
    }

    @Test void lastOwnerCannotBeDemotedOrRemoved() throws Exception {
        Auth owner = login(); UUID org = create(owner), id = membership(owner, org);
        assertStatus(change(owner, org, id, "ADMIN"), 409);
        assertStatus(call("DELETE", memberPath(org, id), owner.bearer(), null), 409);
        assertStatus(call("POST", ROOT + "/" + org + "/transfer-ownership", owner.bearer(), Map.of("memberId", id)), 409);
        assertThat(owners(org)).isEqualTo(1);
    }

    @Test void transfersOwnershipAtomicallyAndRequiresAnActiveExistingTarget() throws Exception {
        Auth owner = login(), member = login(); UUID org = create(owner), target = seed(member, org, MembershipRole.ENGINEER);
        jdbc.update("UPDATE users SET is_active=false WHERE id=?", member.user());
        assertStatus(call("POST", ROOT + "/" + org + "/transfer-ownership", owner.bearer(), Map.of("memberId", target)), 404);
        jdbc.update("UPDATE users SET is_active=true WHERE id=?", member.user());
        assertStatus(call("POST", ROOT + "/" + org + "/transfer-ownership", owner.bearer(), Map.of("memberId", target)), 204);
        assertThat(role(owner, org)).isEqualTo("ADMIN"); assertThat(role(member, org)).isEqualTo("OWNER");
        assertThat(owners(org)).isEqualTo(1);
        assertStatus(call("DELETE", ROOT + "/" + org, owner.bearer(), null), 403);
    }

    @Test void concurrentTransfersCannotUseOutdatedOwnerAuthority() throws Exception {
        Auth owner = login(), a = login(), b = login(); UUID org = create(owner);
        UUID ma = seed(a, org, MembershipRole.ENGINEER), mb = seed(b, org, MembershipRole.VIEWER);
        assertThat(race(() -> call("POST", ROOT + "/" + org + "/transfer-ownership", owner.bearer(), Map.of("memberId", ma)),
                () -> call("POST", ROOT + "/" + org + "/transfer-ownership", owner.bearer(), Map.of("memberId", mb))))
                .containsExactlyInAnyOrder(204, 403);
        assertThat(owners(org)).isEqualTo(1);
    }

    @Test void concurrentOwnerDemotionsPreserveAnOwner() throws Exception {
        Auth a = login(), b = login(); UUID org = create(a), ma = membership(a, org), mb = seed(b, org, MembershipRole.OWNER);
        assertThat(race(() -> change(a, org, ma, "ADMIN"), () -> change(b, org, mb, "ADMIN")))
                .containsExactlyInAnyOrder(200, 409);
        assertThat(owners(org)).isEqualTo(1);
    }

    @Test void roleChangesInvalidateStaleClaimsAndRefreshUsesCurrentDatabaseRole() throws Exception {
        Auth owner = login(), member = login(); UUID org = create(owner), id = seed(member, org, MembershipRole.ADMIN);
        String stale = activate(member, org);
        assertStatus(change(owner, org, id, "VIEWER"), 200);
        assertStatus(call("GET", ROOT, stale, null), 401);
        var refreshed = refresh(member.cookie()); assertThat(refreshed.statusCode()).isEqualTo(200);
        String current = token(refreshed);
        assertThat(decoder.decode(current).getClaimAsString("role")).isEqualTo("VIEWER");
        assertStatus(call("PATCH", ROOT + "/" + org, current, Map.of("name", "Attack")), 403);
        String falseRole = access.issue(member.user(), member.family(), expiry(member), new OrganizationContext(org, MembershipRole.OWNER));
        assertStatus(call("GET", ROOT, falseRole, null), 401);
    }

    @Test void removalClearsHistoricalSessionReferencesAndRefreshDropsTenantClaims() throws Exception {
        Auth owner = login(), member = login(); UUID org = create(owner), id = seed(member, org, MembershipRole.ENGINEER);
        activate(member, org);
        var rotated = refresh(member.cookie()); assertThat(rotated.statusCode()).isEqualTo(200);
        String selected = token(rotated);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE user_id=? AND active_organization_id=?", Integer.class, member.user(), org)).isEqualTo(2);
        assertStatus(call("DELETE", memberPath(org, id), owner.bearer(), null), 204);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE user_id=? AND active_organization_id=?", Integer.class, member.user(), org)).isZero();
        assertStatus(call("GET", ROOT, selected, null), 401);
        var refreshed = refresh(cookie(rotated)); assertThat(refreshed.statusCode()).isEqualTo(200);
        assertThat(decoder.decode(token(refreshed)).getClaims()).doesNotContainKeys("org_id", "role");
        assertStatus(call("GET", ROOT + "/" + org, token(refreshed), null), 404);
    }

    @Test void deactivationHidesOrganizationAndClearsEveryMembersSessionContext() throws Exception {
        Auth owner = login(), member = login(); UUID org = create(owner); seed(member, org, MembershipRole.VIEWER);
        String selectedOwner = activate(owner, org), selectedMember = activate(member, org);
        assertStatus(call("DELETE", ROOT + "/" + org, selectedOwner, null), 204);
        assertThat(jdbc.queryForObject("SELECT is_active FROM organizations WHERE id=?", Boolean.class, org)).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE active_organization_id=?", Integer.class, org)).isZero();
        assertStatus(call("GET", ROOT, selectedMember, null), 401);
        assertStatus(call("GET", ROOT, selectedOwner, null), 401);
        var refreshed = refresh(owner.cookie()); assertThat(refreshed.statusCode()).isEqualTo(200);
        assertThat(tree(call("GET", ROOT, token(refreshed), null)).size()).isZero();
        assertStatus(call("GET", ROOT + "/" + org, token(refreshed), null), 404);
        assertStatus(call("POST", ROOT + "/" + org + "/activate", token(refreshed), null), 404);
    }

    @Test void activationSigningFailureRollsBackSessionContext() throws Exception {
        Auth owner = login(); UUID org = create(owner);
        doThrow(new IllegalStateException("simulated signer failure")).when(access).issue(eq(owner.user()), any(), any(), any());
        try { assertStatus(call("POST", ROOT + "/" + org + "/activate", owner.bearer(), null), 500); }
        finally { reset(access); }
        assertThat(jdbc.queryForObject("SELECT active_organization_id FROM sessions WHERE family_id=?", UUID.class, owner.family())).isNull();
        assertStatus(call("GET", ROOT, owner.bearer(), null), 200);
    }

    @Test void refreshWaitingForMembershipRemovalCannotRestoreACachedOrganizationReference() throws Exception {
        Auth owner = login(), member = login(); UUID org = create(owner), id = seed(member, org, MembershipRole.ENGINEER);
        activate(member, org);
        CountDownLatch beforeOrganizationLock = new CountDownLatch(1), removed = new CountDownLatch(1);
        OrganizationContextService contextSpy = AopTestUtils.getUltimateTargetObject(contexts);
        doAnswer(invocation -> {
            beforeOrganizationLock.countDown();
            if (!removed.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Removal did not complete");
            return invocation.callRealMethod();
        }).when(contextSpy).resolveForIssuance(member.user(), org);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var refreshed = executor.submit(() -> refresh(member.cookie()));
            try {
                assertThat(beforeOrganizationLock.await(10, TimeUnit.SECONDS)).isTrue();
                assertStatus(call("DELETE", memberPath(org, id), owner.bearer(), null), 204);
            } finally { removed.countDown(); }
            var response = refreshed.get(20, TimeUnit.SECONDS);
            assertStatus(response, 200);
            assertThat(decoder.decode(token(response)).getClaims()).doesNotContainKeys("org_id", "role");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE user_id=? AND active_organization_id IS NOT NULL", Integer.class, member.user())).isZero();
        } finally { removed.countDown(); reset(contextSpy); }
    }

    @Test void transferWriteFailureRollsBackBothRoles() throws Exception {
        Auth owner = login(), member = login(); UUID org = create(owner), id = seed(member, org, MembershipRole.ENGINEER);
        doThrow(new IllegalStateException("simulated transfer failure")).when(memberships).saveAllAndFlush(any());
        try {
            assertStatus(call("POST", ROOT + "/" + org + "/transfer-ownership", owner.bearer(), Map.of("memberId", id)), 500);
        } finally { reset(memberships); }
        assertThat(role(owner, org)).isEqualTo("OWNER");
        assertThat(role(member, org)).isEqualTo("ENGINEER");
        assertThat(owners(org)).isEqualTo(1);
    }

    @Test void jwtDecoderRejectsPartialAndMalformedTenantClaims() throws Exception {
        Auth owner = login();
        for (Map<String, String> tenantClaims : List.of(Map.of("org_id", UUID.randomUUID().toString()),
                Map.of("role", "OWNER"), Map.of("org_id", "invalid", "role", "OWNER"),
                Map.of("org_id", UUID.randomUUID().toString(), "role", "SUPER_ADMIN"))) {
            var claims = JwtClaimsSet.builder().claims(map -> map.putAll(decoder.decode(owner.bearer()).getClaims()));
            tenantClaims.forEach(claims::claim);
            String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims.build())).getTokenValue();
            assertStatus(call("GET", ROOT, token, null), 401);
        }
    }

    private Auth login() throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        String password = "organization-test-passphrase";
        assertThat(call("POST", "/api/v1/auth/register", null, Map.of("name", "Member", "email", email, "password", password)).statusCode()).isEqualTo(201);
        var response = call("POST", "/api/v1/auth/login", null, Map.of("email", email, "password", password));
        assertThat(response.statusCode()).isEqualTo(200);
        String bearer = token(response);
        return new Auth(UUID.fromString(tree(response).get("user").get("id").asString()),
                UUID.fromString(decoder.decode(bearer).getClaimAsString("sid")), bearer, cookie(response));
    }
    private UUID create(Auth auth) throws Exception {
        var response = call("POST", ROOT, auth.bearer(), Map.of("name", "Team", "slug", slug()));
        assertThat(response.statusCode()).isEqualTo(201); return id(response);
    }
    private UUID seed(Auth auth, UUID org, MembershipRole role) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO memberships(id,user_id,organization_id,role) VALUES (?,?,?,?)", id, auth.user(), org, role.name()); return id;
    }
    private UUID membership(Auth auth, UUID org) { return jdbc.queryForObject("SELECT id FROM memberships WHERE user_id=? AND organization_id=?", UUID.class, auth.user(), org); }
    private String role(Auth auth, UUID org) { return jdbc.queryForObject("SELECT role FROM memberships WHERE user_id=? AND organization_id=?", String.class, auth.user(), org); }
    private int owners(UUID org) { return jdbc.queryForObject("SELECT count(*) FROM memberships WHERE organization_id=? AND role='OWNER'", Integer.class, org); }
    private String activate(Auth auth, UUID org) throws Exception {
        var response = call("POST", ROOT + "/" + org + "/activate", auth.bearer(), null);
        assertThat(response.statusCode()).isEqualTo(200); return token(response);
    }
    private Instant expiry(Auth auth) { return jdbc.queryForObject("SELECT expires_at FROM sessions WHERE family_id=? AND revoked_at IS NULL", OffsetDateTime.class, auth.family()).toInstant(); }
    private HttpResponse<String> change(Auth auth, UUID org, UUID member, String role) throws Exception { return call("PATCH", memberPath(org, member), auth.bearer(), Map.of("role", role)); }
    private String memberPath(UUID org, UUID member) { return ROOT + "/" + org + "/members/" + member; }
    private String slug() { return "team-" + UUID.randomUUID(); }
    private UUID id(HttpResponse<String> response) { return UUID.fromString(tree(response).get("id").asString()); }
    private String token(HttpResponse<String> response) { return tree(response).get("accessToken").asString(); }
    private JsonNode tree(HttpResponse<String> response) { return json.readTree(response.body()); }
    private String cookie(HttpResponse<String> response) { return response.headers().firstValue("set-cookie").orElseThrow().split(";")[0].substring("opspilot_refresh=".length()); }
    private HttpResponse<String> refresh(String cookie) throws Exception {
        return send(HttpRequest.newBuilder(uri("/api/v1/auth/refresh")).header("Cookie", "opspilot_refresh=" + cookie)
                .header("Origin", "http://localhost:3000").header("X-OpsPilot-CSRF", "1").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.noBody()).build());
    }
    private HttpResponse<String> call(String method, String path, String bearer, Object body) throws Exception {
        var request = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(20));
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        if (body != null) request.header("Content-Type", "application/json");
        return send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build());
    }
    private URI uri(String path) { return URI.create("http://127.0.0.1:" + port + path); }
    private HttpResponse<String> send(HttpRequest request) throws Exception {
        try (var client = HttpClient.newHttpClient()) { return client.send(request, HttpResponse.BodyHandlers.ofString()); }
    }
    private void assertStatus(HttpResponse<String> response, int expected) {
        assertThat(response.statusCode()).as("HTTP status: %s", response.body()).isEqualTo(expected);
        if (expected >= 400) assertThat(response.headers().firstValue("content-type").orElse("")).startsWith("application/problem+json");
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
