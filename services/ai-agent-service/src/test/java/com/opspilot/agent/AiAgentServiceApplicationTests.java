package com.opspilot.agent;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.opspilot.agent.investigation.Investigation;
import com.opspilot.agent.investigation.InvestigationEvidence;
import com.opspilot.agent.investigation.InvestigationEvidenceRepository;
import com.opspilot.agent.investigation.InvestigationRepository;
import com.opspilot.agent.investigation.InvestigationResult;
import com.opspilot.agent.investigation.InvestigationResultRepository;
import com.opspilot.agent.investigation.InvestigationStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.ai.model.ollama.autoconfigure.OllamaChatProperties;
import org.springframework.ai.model.ollama.autoconfigure.OllamaEmbeddingProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AiAgentServiceApplicationTests {

    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final String APP_USER = "agent_test_app";
    private static final String APP_PASSWORD = UUID.randomUUID().toString();
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("postgres");

    @Autowired private EntityManager entityManager;
    @Autowired private TransactionTemplate transaction;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private InvestigationRepository investigations;
    @Autowired private InvestigationResultRepository results;
    @Autowired private InvestigationEvidenceRepository evidence;

    private static final AtomicInteger ollamaRequests = new AtomicInteger();
    private static HttpServer ollamaSentinel;

    @DynamicPropertySource
    static void configureDependencies(DynamicPropertyRegistry properties) throws Exception {
        POSTGRES.start();
        provision(APP_PASSWORD);
        provision(UUID.randomUUID().toString());
        properties.add("spring.datasource.url",
                () -> POSTGRES.getJdbcUrl().replaceFirst("/postgres(?=\\?|$)", "/opspilot_ai_agent"));
        properties.add("spring.datasource.username", () -> APP_USER);
        properties.add("spring.datasource.password", () -> APP_PASSWORD);


        ollamaSentinel = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ollamaSentinel.createContext("/", exchange -> {
            ollamaRequests.incrementAndGet();
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        ollamaSentinel.start();
        properties.add("spring.ai.ollama.base-url",
                () -> "http://127.0.0.1:" + ollamaSentinel.getAddress().getPort());
    }

    private static void provision(String password) throws Exception {
        String script = Path.of("..", "..", "infrastructure", "docker", "postgres", "provision-ai-agent.sh")
                .toAbsolutePath().normalize().toString();
        var command = new ProcessBuilder("sh", script, "--container", POSTGRES.getContainerId())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        command.environment().put("AI_AGENT_DB_USER", APP_USER);
        command.environment().put("AI_AGENT_DB_PASSWORD", password);
        var process = command.start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("AI Agent provisioning timed out");
        }
        assertThat(process.exitValue()).as("AI Agent provisioning").isZero();
    }

    @AfterAll
    static void verifyNoOllamaCalls() {
        POSTGRES.stop();
        if (ollamaSentinel != null) {
            ollamaSentinel.stop(0);
        }
        assertThat(ollamaRequests.get()).as("startup and health must not contact Ollama").isZero();
    }

    @LocalServerPort
    private int port;

    @Test
    void bindsQwenModelsWithoutInference(@Autowired OllamaChatProperties chat,
            @Autowired OllamaEmbeddingProperties embedding) {
        assertThat(chat.getModel()).isEqualTo("qwen3:4b");
        assertThat(embedding.getModel()).isEqualTo("qwen3-embedding:0.6b");
    }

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

    @Test
    void flywayMigratesAsTheDedicatedRole() {
        assertThat(jdbc.queryForObject("select current_database()", String.class)).isEqualTo("opspilot_ai_agent");
        assertThat(jdbc.queryForObject("select current_user", String.class)).isEqualTo(APP_USER);
        assertThat(jdbc.queryForObject("select success from flyway_schema_history where version = '1'", Boolean.class))
                .isTrue();
    }

    @Test
    void preventsDuplicateActiveAttemptsAndAllowsHistoryAndOtherTenants() {
        var organization = UUID.randomUUID();
        var incident = UUID.randomUUID();
        var attempt = create(organization, incident);
        assertThatThrownBy(() -> create(organization, incident)).hasMessageContaining("investigations_one_active");

        var other = create(UUID.randomUUID(), incident);
        assertThat(investigations.findByOrganizationIdAndId(organization, other.getId())).isEmpty();
        transition(attempt, InvestigationStatus.RUNNING);
        assertThatThrownBy(() -> create(organization, incident)).hasMessageContaining("investigations_one_active");
        assertThat(investigations.findTop100ByOrganizationIdAndStatusOrderByCreatedAtDescIdDesc(
                organization, InvestigationStatus.RUNNING)).extracting(Investigation::getId)
                .containsExactly(attempt.getId());
        transition(attempt, InvestigationStatus.COMPLETED);
        var retry = create(organization, incident);
        assertThat(investigations.findTop100ByOrganizationIdAndIncidentIdOrderByCreatedAtDescIdDesc(
                organization, incident)).extracting(Investigation::getId)
                .containsExactlyInAnyOrder(attempt.getId(), retry.getId());
    }

    @Test
    void enforcesLifecycleAndTimestampsEvenForDirectDatabaseWrites() {
        var investigation = create(UUID.randomUUID(), UUID.randomUUID());
        assertThatThrownBy(() -> jdbc.update("update investigations set status = 'FAILED', "
                + "started_at = created_at, completed_at = created_at where id = ?", investigation.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update investigations set status = 'RUNNING', "
                + "started_at = created_at - interval '1 second' where id = ?", investigation.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
        transition(investigation, InvestigationStatus.CANCELLED);
        var cancelled = investigations.findByOrganizationIdAndId(investigation.getOrganizationId(), investigation.getId())
                .orElseThrow();
        assertThat(cancelled.getStartedAt()).isNull();
        assertThat(cancelled.getCompletedAt()).isEqualTo(NOW.plusSeconds(1));
        assertThatThrownBy(() -> jdbc.update("update investigations set started_at = created_at where id = ?",
                investigation.getId())).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> cancelled.transitionTo(InvestigationStatus.RUNNING, NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> jdbc.update("update investigations set status = 'PENDING', completed_at = null "
                + "where id = ?", investigation.getId())).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void rejectsStaleJpaUpdates() {
        var investigation = create(UUID.randomUUID(), UUID.randomUUID());
        var stale = investigations.findByOrganizationIdAndId(investigation.getOrganizationId(), investigation.getId())
                .orElseThrow();
        transition(investigation, InvestigationStatus.RUNNING);
        stale.transitionTo(InvestigationStatus.CANCELLED, NOW.plusSeconds(2));
        assertThatThrownBy(() -> transaction.executeWithoutResult(ignored -> {
            entityManager.merge(stale);
            entityManager.flush();
        })).isInstanceOf(OptimisticLockException.class);
        var current = investigations.findByOrganizationIdAndId(investigation.getOrganizationId(), investigation.getId())
                .orElseThrow();
        assertThat(current.getStatus()).isEqualTo(InvestigationStatus.RUNNING);
        assertThat(current.getVersion()).isEqualTo(1L);
    }

    @Test
    void storesResultAndEvidenceAndRejectsCrossTenantForeignKeys() {
        var tenant = UUID.randomUUID();
        var otherTenant = UUID.randomUUID();
        var investigation = create(tenant, UUID.randomUUID());
        transition(investigation, InvestigationStatus.RUNNING);
        transaction.executeWithoutResult(ignored -> {
            var current = entityManager.find(Investigation.class, investigation.getId());
            current.transitionTo(InvestigationStatus.COMPLETED, NOW.plusSeconds(2));
            entityManager.persist(new InvestigationResult(current, "A suspected cause", "Test summary",
                    List.of("Review the captured observations"), InvestigationResult.Confidence.LOW,
                    List.of("No request logs available"), "fixture-model", NOW.plusSeconds(2)));
            entityManager.persist(new InvestigationEvidence(current, InvestigationEvidence.SourceType.ALERT,
                    "alert-reference", "Captured alert content", NOW));
        });
        assertThat(results.findByOrganizationIdAndInvestigationId(tenant, investigation.getId()).orElseThrow()
                .getLimitations()).containsExactly("No request logs available");
        assertThat(evidence.findTop100ByOrganizationIdAndInvestigationIdOrderByCapturedAtAscIdAsc(
                tenant, investigation.getId())).extracting(InvestigationEvidence::getSourceReference)
                .containsExactly("alert-reference");
        assertThat(results.findByOrganizationIdAndInvestigationId(otherTenant, investigation.getId())).isEmpty();
        assertThat(evidence.findTop100ByOrganizationIdAndInvestigationIdOrderByCapturedAtAscIdAsc(
                otherTenant, investigation.getId())).isEmpty();
        assertThatThrownBy(() -> jdbc.update("update investigation_results set organization_id = ? "
                + "where investigation_id = ?", otherTenant, investigation.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update investigation_evidence set organization_id = ? "
                + "where investigation_id = ?", otherTenant, investigation.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update investigation_results set recovery_steps = '[1]'::jsonb "
                + "where investigation_id = ?", investigation.getId())).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void boundsEachCollectionAndOrdersItDeterministically() {
        var tenant = UUID.randomUUID();
        var incident = UUID.randomUUID();
        var first = create(tenant, incident);
        transition(first, InvestigationStatus.CANCELLED);
        transaction.executeWithoutResult(ignored -> {
            for (int i = 1; i <= 100; i++) {
                var attempt = new Investigation(tenant, incident, UUID.randomUUID(), NOW.plusSeconds(i));
                entityManager.persist(attempt);
                entityManager.flush();
                attempt.transitionTo(InvestigationStatus.CANCELLED, NOW.plusSeconds(i));
                entityManager.flush();
            }
            for (int i = 0; i <= 100; i++) {
                entityManager.persist(new InvestigationEvidence(first, InvestigationEvidence.SourceType.INCIDENT_DETAILS,
                        "reference-" + i, "Captured content", NOW.plusSeconds(i)));
            }
        });
        assertThat(investigations.findTop100ByOrganizationIdAndIncidentIdOrderByCreatedAtDescIdDesc(tenant, incident))
                .hasSize(100).first().extracting(Investigation::getCreatedAt).isEqualTo(NOW.plusSeconds(100));
        assertThat(investigations.findTop100ByOrganizationIdAndStatusOrderByCreatedAtDescIdDesc(
                tenant, InvestigationStatus.CANCELLED)).hasSize(100);
        assertThat(evidence.findTop100ByOrganizationIdAndInvestigationIdOrderByCapturedAtAscIdAsc(
                tenant, first.getId())).hasSize(100).last().extracting(InvestigationEvidence::getSourceReference)
                .isEqualTo("reference-99");
    }

    private Investigation create(UUID tenant, UUID incident) {
        return transaction.execute(ignored -> {
            var investigation = new Investigation(tenant, incident, UUID.randomUUID(), NOW);
            entityManager.persist(investigation);
            entityManager.flush();
            return investigation;
        });
    }

    private void transition(Investigation investigation, InvestigationStatus status) {
        transaction.executeWithoutResult(ignored -> entityManager.find(Investigation.class, investigation.getId())
                .transitionTo(status, NOW.plusSeconds(status == InvestigationStatus.COMPLETED ? 2 : 1)));
    }

    private HttpResponse<String> get(HttpClient client, String endpoint) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/actuator/" + endpoint))
                .timeout(Duration.ofSeconds(5)).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
