package com.opspilot.monitoring.healthcheck.execution;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.opspilot.monitoring.healthcheck.entity.HealthCheckConfig;
import com.opspilot.monitoring.healthcheck.entity.HealthCheckResult;
import com.opspilot.monitoring.healthcheck.repository.HealthCheckConfigRepository;
import com.opspilot.monitoring.healthcheck.repository.HealthCheckResultRepository;
import com.opspilot.monitoring.healthstate.entity.ServiceHealthState;
import com.opspilot.monitoring.healthstate.enums.HealthStatus;
import com.opspilot.monitoring.healthstate.repository.ServiceHealthStateRepository;
import com.opspilot.monitoring.service.entity.MonitoredService;
import com.opspilot.monitoring.service.enums.ServiceEnvironment;
import com.opspilot.monitoring.service.enums.ServiceType;
import com.opspilot.monitoring.service.repository.MonitoredServiceRepository;
import com.opspilot.monitoring.support.MonitoringPostgresTest;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome.Kind.*;
import static com.opspilot.monitoring.healthstate.enums.HealthStatus.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@ActiveProfiles("test")
class AutomaticHealthCheckTests extends MonitoringPostgresTest {
    private static final InetAddress LOOPBACK = InetAddress.ofLiteral("127.0.0.1");
    private static final AtomicInteger HTTP_STATUS = new AtomicInteger(204);
    private static final AtomicInteger CONTACTS = new AtomicInteger();
    private static final HttpServer SERVER = startServer();

    @DynamicPropertySource
    static void automaticScheduler(DynamicPropertyRegistry registry) {
        String jdbcUrl = isolatedSchemaUrl("scheduler_http");
        registry.add("spring.datasource.url", () -> jdbcUrl);
        registry.add("monitoring.scheduler.enabled", () -> true);
        registry.add("monitoring.scheduler.poll-interval-ms", () -> 100);
        registry.add("monitoring.checks.development-allowlist", () -> "probe.invalid:" + SERVER.getAddress().getPort());
    }

    @TestConfiguration
    static class FixtureDns {
        @Bean
        @Primary
        HttpHealthCheckExecutor fixtureExecutor(OutboundDestinationPolicy policy) {
            return new HttpHealthCheckExecutor(policy, host -> List.of(LOOPBACK), HttpHealthCheckExecutor.MAX_IN_FLIGHT);
        }
    }

    @Autowired private MonitoredServiceRepository services;
    @Autowired private HealthCheckConfigRepository configs;
    @Autowired private ServiceHealthStateRepository states;
    @Autowired private HealthCheckResultRepository results;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void pollsAutomaticallyAndPersistsSuccessFailureAndRecoveryThroughSecureHttpExecutor() {
        UUID tenant = UUID.randomUUID();
        var service = services.saveAndFlush(new MonitoredService(tenant, "Fixture", "fixture", null,
                ServiceEnvironment.TEST, ServiceType.HTTP_API, null, UUID.randomUUID()));
        states.saveAndFlush(new ServiceHealthState(tenant, service.getId()));
        var config = new HealthCheckConfig(tenant, service.getId(), "http://probe.invalid:" + SERVER.getAddress().getPort() + "/health");
        config.configureTiming(30, 5000, 2, 2);
        configs.saveAndFlush(config);

        runNext(config, 204, 1, HEALTHY);
        runNext(config, 503, 2, DEGRADED);
        runNext(config, 503, 3, DOWN);
        runNext(config, 204, 4, DOWN);
        runNext(config, 204, 5, HEALTHY);

        var history = results.findTop100ByOrganizationIdAndServiceIdOrderByCheckedAtDescIdDesc(tenant, service.getId());
        assertThat(history).extracting(HealthCheckResult::getOutcomeKind)
                .containsExactly(SUCCESS, SUCCESS, TARGET_FAILURE, TARGET_FAILURE, SUCCESS);
        assertThat(history).extracting(HealthCheckResult::getExecutionId).doesNotContainNull().doesNotHaveDuplicates();
        assertThat(CONTACTS.get()).isEqualTo(5);
    }

    private void runNext(HealthCheckConfig config, int status, int count, HealthStatus expected) {
        HTTP_STATUS.set(status);
        jdbc.update("update health_check_configs set next_check_at = clock_timestamp() where id = ?", config.getId());
        await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
            assertThat(results.count()).isEqualTo(count);
            assertThat(states.findByOrganizationIdAndServiceId(config.getOrganizationId(), config.getServiceId())
                    .orElseThrow().getStatus()).isEqualTo(expected);
        });
    }

    @AfterAll
    static void stopServer() {
        SERVER.stop(0);
    }

    private static HttpServer startServer() {
        try {
            var server = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
            server.createContext("/health", exchange -> {
                try (exchange) {
                    CONTACTS.incrementAndGet();
                    exchange.sendResponseHeaders(HTTP_STATUS.get(), -1);
                }
            });
            server.start();
            return server;
        } catch (IOException failure) {
            throw new IllegalStateException("Could not start the local health check fixture", failure);
        }
    }
}
