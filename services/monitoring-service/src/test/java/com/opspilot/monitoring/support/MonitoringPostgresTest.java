package com.opspilot.monitoring.support;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class MonitoringPostgresTest {
    private static final String APP_USER = "monitoring_test_app";
    private static final String APP_PASSWORD = UUID.randomUUID().toString();
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("postgres")
            .withUsername("monitoring_test_admin")
            .withPassword(UUID.randomUUID().toString());

    static {
        POSTGRES.start();
        provisionDatabase();
    }

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", MonitoringPostgresTest::databaseUrl);
        properties.add("spring.datasource.username", () -> APP_USER);
        properties.add("spring.datasource.password", () -> APP_PASSWORD);
    }

    protected static String isolatedSchemaUrl(String schema) {
        String url = databaseUrl();
        try (var connection = DriverManager.getConnection(url, APP_USER, APP_PASSWORD);
                var statement = connection.createStatement()) {
            statement.execute("create schema if not exists " + schema);
        } catch (SQLException failure) {
            throw new IllegalStateException("Could not isolate the scheduler test schema", failure);
        }
        return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
    }

    private static String databaseUrl() {
        return POSTGRES.getJdbcUrl().replaceFirst("/postgres(?=\\?|$)", "/opspilot_monitoring");
    }

    protected static void provisionDatabase() {
        Path script = Path.of("..", "..", "infrastructure", "docker", "postgres", "provision-monitoring.sh")
                .toAbsolutePath().normalize();
        var command = new ProcessBuilder("sh", script.toString(), "--container", POSTGRES.getContainerId())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        command.environment().put("MONITORING_DB_USER", APP_USER);
        command.environment().put("MONITORING_DB_PASSWORD", APP_PASSWORD);
        try {
            Process process = command.start();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IllegalStateException("Monitoring provisioning timed out");
            }
            if (process.exitValue() != 0) {
                throw new IllegalStateException("Monitoring provisioning exited with status " + process.exitValue());
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Could not run the Monitoring provisioning script", failure);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Monitoring provisioning was interrupted", failure);
        }
    }
}
