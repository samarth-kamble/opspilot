package com.opspilot.identity;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.opspilot.identity.account.entity.Account;
import com.opspilot.identity.account.enums.Provider;
import com.opspilot.identity.account.repository.AccountRepository;
import com.opspilot.identity.membership.entity.Membership;
import com.opspilot.identity.membership.enums.MembershipRole;
import com.opspilot.identity.membership.repository.MembershipRepository;
import com.opspilot.identity.organization.entity.Organization;
import com.opspilot.identity.organization.repository.OrganizationRepository;
import com.opspilot.identity.session.entity.Session;
import com.opspilot.identity.session.repository.SessionRepository;
import com.opspilot.identity.user.entity.User;
import com.opspilot.identity.user.repository.UserRepository;
import com.opspilot.identity.verification.entity.Verification;
import com.opspilot.identity.verification.enums.VerificationType;
import com.opspilot.identity.verification.repository.VerificationRepository;
import jakarta.persistence.EntityManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.*;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class IdentityServiceApplicationTests {

    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("opspilot_identity")
            .withUsername("identity_test")
            .withPassword("ephemeral-test-password");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", postgres::getJdbcUrl);
        properties.add("spring.datasource.username", postgres::getUsername);
        properties.add("spring.datasource.password", postgres::getPassword);
    }

    @LocalServerPort
    private int port;

    @Test
    void exposesHealthAndProbesWithoutExposingEnvironment() throws Exception {
        try (HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5)).build()) {
            for (String endpoint : new String[] {"health", "health/liveness", "health/readiness"}) {
                HttpResponse<String> response = get(client, endpoint);
                assertThat(response.statusCode()).as(endpoint).isEqualTo(200);
                var json = JsonMapper.builder().build();
                var health = json.readTree(response.body());
                assertThat(health.get("status")).as(endpoint).isEqualTo(json.readTree("\"UP\""));
                assertThat(health.has("components")).isFalse();
                assertThat(health.has("details")).isFalse();
            }
            assertThat(get(client, "env").statusCode()).isEqualTo(404);
        }
    }

    private HttpResponse<String> get(HttpClient client, String endpoint) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/actuator/" + endpoint))
                .timeout(Duration.ofSeconds(5)).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;
    @Autowired EntityManager entityManager;
    @Autowired TransactionTemplate transactions;
    @Autowired UserRepository users;
    @Autowired OrganizationRepository organizations;
    @Autowired AccountRepository accounts;
    @Autowired MembershipRepository memberships;
    @Autowired SessionRepository sessions;
    @Autowired VerificationRepository verifications;

    @Test
    void migrationsAreAppliedAndRepeatableWithoutSchemaChanges() {
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(flyway.info().current().getVersion().toString()).isEqualTo("3");
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.queryForList("SELECT tablename FROM pg_tables WHERE schemaname = 'public'", String.class))
                .contains("users", "organizations", "accounts", "memberships", "sessions", "verifications");
    }

    @Test
    void repositoriesRoundTripPostgresTypesAndNormalizeEmail() throws Exception {
        InetAddress address = InetAddress.getByName("2001:db8::1");
        transactions.executeWithoutResult(status -> {
            User user = new User();
            user.setName("Persistence test");
            String localPart = UUID.randomUUID().toString();
            user.setEmail("  " + localPart + "@EXAMPLE.COM  ");
            users.saveAndFlush(user);
            assertThat(user.getEmail()).isEqualTo(localPart + "@example.com");
            assertThat(user.isActive()).isTrue();
            assertThat(user.isEmailVerified()).isFalse();

            Organization org = new Organization();
            org.setName("Test organization");
            org.setSlug(UUID.randomUUID().toString());
            org.setMetadata(Map.of("region", "test", "enabled", true));
            organizations.saveAndFlush(org);

            Membership member = new Membership();
            member.setUserId(user.getId());
            member.setOrganizationId(org.getId());
            member.setRole(MembershipRole.OWNER);
            memberships.saveAndFlush(member);

            Account account = new Account();
            account.setUserId(user.getId());
            account.setProvider(Provider.GITHUB);
            account.setAccountId(UUID.randomUUID().toString());
            accounts.saveAndFlush(account);

            Instant expiry = Instant.parse("2030-01-01T12:00:00Z");
            Session session = new Session();
            session.setUserId(user.getId());
            session.setActiveOrganizationId(org.getId());
            session.setTokenHash(testHash());
            session.setFamilyId(UUID.randomUUID());
            session.setIpAddress(address);
            session.setExpiresAt(expiry);
            sessions.saveAndFlush(session);

            Verification verification = new Verification();
            verification.setIdentifier(user.getEmail());
            verification.setType(VerificationType.EMAIL_VERIFICATION);
            verification.setValueHash(testHash());
            verification.setExpiresAt(expiry);
            verifications.saveAndFlush(verification);
            entityManager.clear();

            assertThat(users.findByEmail("  " + user.getEmail().toUpperCase() + "  ")).isPresent();
            assertThat(organizations.findBySlug(org.getSlug()).orElseThrow().getMetadata())
                    .containsEntry("region", "test").containsEntry("enabled", true);
            assertThat(accounts.findByProviderAndAccountId(Provider.GITHUB, account.getAccountId())).isPresent();
            assertThat(memberships.findByUserIdAndOrganizationId(user.getId(), org.getId()).orElseThrow().getRole())
                    .isEqualTo(MembershipRole.OWNER);
            Session loaded = sessions.findByTokenHash(session.getTokenHash()).orElseThrow();
            assertThat(loaded.getIpAddress()).isEqualTo(address);
            assertThat(loaded.getExpiresAt()).isEqualTo(expiry);
            assertThat(loaded.getCreatedAt()).isNotNull();
            assertThat(verifications.findByValueHashAndType(verification.getValueHash(), verification.getType())).isPresent();
            assertThat(jdbc.queryForObject("SELECT provider_id FROM accounts WHERE id = ?", String.class, account.getId()))
                    .isEqualTo("github");
        });
    }

    @Test
    void databaseRejectsDuplicateAndUnnormalizedEmails() {
        UUID unicode = UUID.randomUUID();
        rejects("23514", "INSERT INTO users(id,name,email) VALUES (?, 'Invalid', ?)", unicode, unicode + "Ä@example.com");
        UUID user = user();
        String email = jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, user);
        rejects("23505", "INSERT INTO users(id,name,email) VALUES (?, 'Duplicate', ?)", UUID.randomUUID(), email);
        rejects("23514", "INSERT INTO users(id,name,email) VALUES (?, 'Invalid', ?)", UUID.randomUUID(), email.toUpperCase());
        rejects("23514", "INSERT INTO users(id,name,email) VALUES (?, 'Invalid', ?)", UUID.randomUUID(), " " + email);
        rejects("23514", "INSERT INTO users(id,name,email) VALUES (?, 'Invalid', '')", UUID.randomUUID());
    }

    @Test
    void membershipsAndActiveOrganizationsAreIsolatedOnInsertUpdateAndDelete() {
        UUID user = user(), other = user(), org = organization(), foreignOrg = organization();
        UUID membership = UUID.randomUUID();
        jdbc.update("INSERT INTO memberships(id,user_id,organization_id,role) VALUES (?,?,?,'ENGINEER')", membership, user, org);
        rejects("23505", "INSERT INTO memberships(id,user_id,organization_id,role) VALUES (?,?,?,'VIEWER')", UUID.randomUUID(), user, org);
        rejects("23514", "INSERT INTO memberships(id,user_id,organization_id,role) VALUES (?,?,?,'ROOT')", UUID.randomUUID(), other, org);
        rejects("23503", "INSERT INTO memberships(id,user_id,organization_id,role) VALUES (?,?,?,'ADMIN')", UUID.randomUUID(), UUID.randomUUID(), org);
        rejects("23503", "INSERT INTO memberships(id,user_id,organization_id,role) VALUES (?,?,?,'ADMIN')", UUID.randomUUID(), user, UUID.randomUUID());
        UUID session = session(user, org);
        session(other, null); // A session does not need an organization.
        rejects("23503", "UPDATE sessions SET active_organization_id = ? WHERE id = ?", foreignOrg, session);
        rejects("23503", "UPDATE sessions SET user_id = ? WHERE id = ?", other, session);
        rejects("23503", "DELETE FROM memberships WHERE id = ?", membership);
        rejects("23503", "DELETE FROM organizations WHERE id = ?", org);
        rejects("23503", "DELETE FROM users WHERE id = ?", user);
        rejects("23503", "INSERT INTO sessions(id,user_id,active_organization_id,token_hash,family_id,expires_at) VALUES (?,?,?,?,?,now())",
                UUID.randomUUID(), other, org, testHash(), UUID.randomUUID());
        jdbc.update("UPDATE sessions SET active_organization_id = NULL WHERE id = ?", session);
        assertThat(jdbc.update("DELETE FROM memberships WHERE id = ?", membership)).isEqualTo(1);
    }

    @Test
    void accountsValidateProvidersUniquenessAndDisableOAuthTokenStorage() {
        UUID user = user();
        String account = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO accounts(id,user_id,account_id,provider_id) VALUES (?,?,?,'google')", UUID.randomUUID(), user, account);
        rejects("23505", "INSERT INTO accounts(id,user_id,account_id,provider_id) VALUES (?,?,?,'google')", UUID.randomUUID(), user, account);
        rejects("23514", "INSERT INTO accounts(id,user_id,account_id,provider_id) VALUES (?,?,?,'unsupported')", UUID.randomUUID(), user, account);
        rejects("23503", "INSERT INTO accounts(id,user_id,account_id,provider_id) VALUES (?,?,?,'github')", UUID.randomUUID(), UUID.randomUUID(), account);
        for (String column : new String[]{"access_token", "refresh_token", "id_token"}) {
            rejects("23514", "UPDATE accounts SET " + column + " = 'forbidden' WHERE account_id = ?", account);
        }
    }

    @Test
    void sessionAndVerificationHashesAreUniqueAndTypesAreChecked() {
        UUID user = user();
        UUID session = session(user, null);
        String hash = jdbc.queryForObject("SELECT token_hash FROM sessions WHERE id = ?", String.class, session);
        rejects("23505", "INSERT INTO sessions(id,user_id,token_hash,family_id,expires_at) VALUES (?,?,?,?,now())", UUID.randomUUID(), user, hash, UUID.randomUUID());
        rejects("23502", "INSERT INTO sessions(id,user_id,token_hash,family_id) VALUES (?,?,?,?)", UUID.randomUUID(), user, testHash(), UUID.randomUUID());
        String valueHash = testHash();
        jdbc.update("INSERT INTO verifications(id,identifier,value_hash,type,expires_at) VALUES (?,'test',?,'PASSWORD_RESET',now())", UUID.randomUUID(), valueHash);
        rejects("23505", "INSERT INTO verifications(id,identifier,value_hash,type,expires_at) VALUES (?,'test',?,'EMAIL_VERIFICATION',now())", UUID.randomUUID(), valueHash);
        rejects("23514", "INSERT INTO verifications(id,identifier,value_hash,type,expires_at) VALUES (?,'test',?,'UNKNOWN',now())", UUID.randomUUID(), testHash());
        Instant previous = jdbc.queryForObject("SELECT updated_at FROM users WHERE id = ?", java.time.OffsetDateTime.class, user).toInstant();
        jdbc.update("UPDATE users SET name = 'Updated' WHERE id = ?", user);
        assertThat(jdbc.queryForObject("SELECT updated_at FROM users WHERE id = ?", java.time.OffsetDateTime.class, user).toInstant())
                .isAfterOrEqualTo(previous);
    }

    private UUID user() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,name,email) VALUES (?, 'Test', ?)", id, id + "@example.com");
        return id;
    }

    private UUID organization() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO organizations(id,name,slug) VALUES (?, 'Test', ?)", id, id.toString());
        return id;
    }

    private UUID session(UUID user, UUID org) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO sessions(id,user_id,active_organization_id,token_hash,family_id,expires_at) VALUES (?,?,?,?,?,now() + interval '1 hour')",
                id, user, org, testHash(), UUID.randomUUID());
        return id;
    }

    private static String testHash() {
        // Opaque synthetic digest fixture, never a real token.
        return UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
    }

    private void rejects(String sqlState, String sql, Object... args) {
        DataIntegrityViolationException failure = catchThrowableOfType(DataIntegrityViolationException.class,
                () -> jdbc.update(sql, args));
        assertThat(failure).isNotNull();
        assertThat(failure.getMostSpecificCause()).isInstanceOf(SQLException.class);
        assertThat(((SQLException) failure.getMostSpecificCause()).getSQLState()).isEqualTo(sqlState);
    }
}
