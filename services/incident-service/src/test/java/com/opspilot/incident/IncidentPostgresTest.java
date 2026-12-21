package com.opspilot.incident;

import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class IncidentPostgresTest {
    private static final String APP_USER = "incident_test_app";
    private static final String APP_PASSWORD = UUID.randomUUID().toString();
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("postgres")
            .withUsername("incident_test_admin")
            .withPassword(UUID.randomUUID().toString());

    static {
        POSTGRES.start();
        provisionDatabase();
    }

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", IncidentPostgresTest::databaseUrl);
        properties.add("spring.datasource.username", () -> APP_USER);
        properties.add("spring.datasource.password", () -> APP_PASSWORD);
    }


    private static String databaseUrl() {
        return POSTGRES.getJdbcUrl().replaceFirst("/postgres(?=\\?|$)", "/opspilot_incident");
    }

    protected static void provisionDatabase() {
        Path script = Path.of("..", "..", "infrastructure", "docker", "postgres", "provision-incident.sh")
                .toAbsolutePath().normalize();
        var command = new ProcessBuilder("sh", script.toString(), "--container", POSTGRES.getContainerId())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        command.environment().put("INCIDENT_DB_USER", APP_USER);
        command.environment().put("INCIDENT_DB_PASSWORD", APP_PASSWORD);
        try {
            Process process = command.start();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IllegalStateException("Incident provisioning timed out");
            }
            if (process.exitValue() != 0) {
                throw new IllegalStateException("Incident provisioning exited with status " + process.exitValue());
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Could not run the Incident provisioning script", failure);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Incident provisioning was interrupted", failure);
        }
    }
}
