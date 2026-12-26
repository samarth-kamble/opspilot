package com.opspilot.monitoring;

import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import com.opspilot.monitoring.healthcheck.entity.HealthCheckConfig;
import com.opspilot.monitoring.healthcheck.entity.HealthCheckResult;
import com.opspilot.monitoring.healthcheck.enums.HealthCheckErrorType;
import com.opspilot.monitoring.healthcheck.enums.HealthCheckMethod;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MonitoringPersistenceTests extends MonitoringPostgresTest {
    private static final Instant CHECKED_AT = Instant.parse("2026-12-14T08:00:00Z");
    private static final String ENDPOINT = "https://service.example.test/health";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private MonitoredServiceRepository services;
    @Autowired private HealthCheckConfigRepository configs;
    @Autowired private ServiceHealthStateRepository states;
    @Autowired private HealthCheckResultRepository results;

    @Test
    void flywayAndHibernateInitializeMonitoringTablesWithDedicatedCredentials() {
        assertThat(jdbc.queryForObject("select current_database()", String.class)).isEqualTo("opspilot_monitoring");
        assertThat(jdbc.queryForObject(
                "select rolsuper or rolcreatedb or rolcreaterole from pg_roles where rolname = current_user", Boolean.class))
                .isFalse();
        assertThat(jdbc.queryForList("select version from flyway_schema_history where success", String.class))
                .containsExactlyInAnyOrder("1", "2", "3", "4", "5", "6", "7", "8", "9", "10");
        assertThat(jdbc.queryForList("""
                select table_name from information_schema.tables where table_schema = 'public'
                """, String.class)).contains("services", "health_check_configs", "service_health_states", "health_check_results");
    }

    @Test
    void provisionsExistingDatabaseAgainWithoutDiscardingData() {
        var saved = saveService(UUID.randomUUID(), "provisioning");
        provisionDatabase();
        assertThat(services.findByOrganizationIdAndId(saved.getOrganizationId(), saved.getId())).isPresent();
    }

    @Test
    void persistsAllFourEntitiesAndReadsTenantScopedRelationships() {
        UUID tenant = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        var service = saveService(tenant, "api");
        var config = configs.saveAndFlush(new HealthCheckConfig(tenant, service.getId(), ENDPOINT));
        states.saveAndFlush(new ServiceHealthState(tenant, service.getId()));
        results.saveAndFlush(new HealthCheckResult(tenant, service.getId(), config.getId(), false,
                null, 5000L, HealthCheckErrorType.TIMEOUT, "Check timed out", CHECKED_AT));

        var storedService = services.findByOrganizationIdAndId(tenant, service.getId()).orElseThrow();
        var storedConfig = configs.findByOrganizationIdAndServiceId(tenant, service.getId()).orElseThrow();
        var storedState = states.findByOrganizationIdAndServiceId(tenant, service.getId()).orElseThrow();
        var history = results.findTop100ByOrganizationIdAndServiceIdOrderByCheckedAtDescIdDesc(tenant, service.getId());

        assertThat(storedService.getEnvironment()).isEqualTo(ServiceEnvironment.PRODUCTION);
        assertThat(storedService.getServiceType()).isEqualTo(ServiceType.HTTP_API);
        assertThat(storedService.isActive()).isTrue();
        assertThat(storedService.getCreatedAt()).isNotNull();
        assertThat(storedService.getUpdatedAt()).isNotNull();
        assertThat(storedConfig.getServiceId()).isEqualTo(storedService.getId());
        assertThat(storedConfig.getMethod()).isEqualTo(HealthCheckMethod.GET);
        assertThat(storedConfig.getExpectedStatusMin()).isEqualTo(200);
        assertThat(storedConfig.getExpectedStatusMax()).isEqualTo(299);
        assertThat(storedConfig.getIntervalSeconds()).isEqualTo(30);
        assertThat(storedConfig.getTimeoutMs()).isEqualTo(5000);
        assertThat(storedConfig.getFailureThreshold()).isEqualTo(3);
        assertThat(storedConfig.getRecoveryThreshold()).isEqualTo(2);
        assertThat(storedConfig.isEnabled()).isTrue();
        assertThat(storedState.getStatus()).isEqualTo(HealthStatus.UNKNOWN);
        assertThat(storedState.getVersion()).isZero();
        assertThat(storedState.getStatusChangedAt()).isNotNull();
        assertThat(history).singleElement().satisfies(result -> {
            assertThat(result.getHealthCheckConfigId()).isEqualTo(storedConfig.getId());
            assertThat(result.getServiceId()).isEqualTo(storedService.getId());
            assertThat(result.getErrorType()).isEqualTo(HealthCheckErrorType.TIMEOUT);
            assertThat(result.getCheckedAt()).isEqualTo(CHECKED_AT);
        });
        assertThat(services.findByOrganizationIdAndId(other, service.getId())).isEmpty();
        assertThat(configs.findByOrganizationIdAndServiceId(other, service.getId())).isEmpty();
        assertThat(states.findByOrganizationIdAndServiceId(other, service.getId())).isEmpty();
        assertThat(results.findTop100ByOrganizationIdAndServiceIdOrderByCheckedAtDescIdDesc(other, service.getId()))
                .isEmpty();
    }

    @Test
    void enforcesCaseInsensitiveSlugsWithinEachOrganization() {
        UUID tenant = UUID.randomUUID();
        var original = saveService(tenant, "Public-API");
        saveService(UUID.randomUUID(), "public-api");

        expectConstraint("23505", () -> saveService(tenant, "PUBLIC-api"));
        assertThat(services.findByOrganizationIdAndSlugIgnoreCase(tenant, "public-api"))
                .get().extracting(MonitoredService::getId).isEqualTo(original.getId());
        assertThat(services.findByOrganizationIdOrderByIdAsc(tenant, PageRequest.of(0, 10)).getContent())
                .extracting(MonitoredService::getId).containsExactly(original.getId());
    }

    @Test
    void rejectsCrossTenantAndMismatchedServiceRelationships() {
        UUID tenant = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        var service = saveService(tenant, "one");
        var sibling = saveService(tenant, "two");
        var config = configs.saveAndFlush(new HealthCheckConfig(tenant, service.getId(), ENDPOINT));

        expectConstraint("23503", () -> configs.saveAndFlush(new HealthCheckConfig(other, sibling.getId(), ENDPOINT)));
        expectConstraint("23503", () -> states.saveAndFlush(new ServiceHealthState(other, service.getId())));
        expectConstraint("23503", () -> results.saveAndFlush(success(other, service.getId(), config.getId(), CHECKED_AT)));
        expectConstraint("23503", () -> results.saveAndFlush(success(tenant, sibling.getId(), config.getId(), CHECKED_AT)));
    }

    @Test
    void restrictsEachServiceToOneConfigurationAndOneState() {
        UUID tenant = UUID.randomUUID();
        var service = saveService(tenant, "unique");
        configs.saveAndFlush(new HealthCheckConfig(tenant, service.getId(), ENDPOINT));
        states.saveAndFlush(new ServiceHealthState(tenant, service.getId()));

        expectConstraint("23505", () -> configs.saveAndFlush(new HealthCheckConfig(tenant, service.getId(), ENDPOINT)));
        expectConstraint("23505", () -> jdbc.update("""
                insert into service_health_states (organization_id, service_id) values (?, ?)
                """, tenant, service.getId()));
    }

    @Test
    void databaseRejectsInvalidConfigurationAndResultValues() {
        UUID tenant = UUID.randomUUID();
        var service = saveService(tenant, "constraints");
        var config = configs.saveAndFlush(new HealthCheckConfig(tenant, service.getId(), ENDPOINT));
        var result = results.saveAndFlush(success(tenant, service.getId(), config.getId(), CHECKED_AT));
        states.saveAndFlush(new ServiceHealthState(tenant, service.getId()));

        for (String change : List.of("method='POST'", "expected_status_min=99", "expected_status_max=600",
                "expected_status_min=300", "interval_seconds=0", "timeout_ms=0", "timeout_ms=30000",
                "failure_threshold=0", "recovery_threshold=0")) {
            expectConstraint("23514", () -> jdbc.update("update health_check_configs set " + change + " where id = ?", config.getId()));
        }

        jdbc.update("update health_check_configs set interval_seconds=2147483647 where id = ?", config.getId());
        expectConstraint("23514", () -> jdbc.update("update services set environment='INVALID' where id = ?", service.getId()));
        expectConstraint("23514", () -> jdbc.update("update services set service_type='INVALID' where id = ?", service.getId()));
        expectConstraint("23514", () -> jdbc.update("update service_health_states set status='INVALID' where service_id = ?", service.getId()));
        expectConstraint("23514", () -> jdbc.update("update service_health_states set consecutive_failures=-1 where service_id = ?", service.getId()));
        expectConstraint("23514", () -> jdbc.update("update service_health_states set last_response_time_ms=-1 where service_id = ?", service.getId()));
        for (String change : List.of("status_code=600", "response_time_ms=-1", "error_type='INVALID'")) {
            expectConstraint("23514", () -> jdbc.update("update health_check_results set " + change + " where id = ?", result.getId()));
        }
    }

    @Test
    void rejectsAStaleHealthStateUpdateWithOptimisticLocking() {
        UUID tenant = UUID.randomUUID();
        var service = saveService(tenant, "versioned");
        states.saveAndFlush(new ServiceHealthState(tenant, service.getId()));
        var first = states.findByOrganizationIdAndServiceId(tenant, service.getId()).orElseThrow();
        var stale = states.findByOrganizationIdAndServiceId(tenant, service.getId()).orElseThrow();

        first.changeStatus(HealthStatus.HEALTHY, CHECKED_AT);
        assertThat(states.saveAndFlush(first).getVersion()).isEqualTo(1L);
        stale.changeStatus(HealthStatus.DOWN, CHECKED_AT.plusSeconds(1));
        assertThatThrownBy(() -> states.saveAndFlush(stale)).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(states.findByOrganizationIdAndServiceId(tenant, service.getId()).orElseThrow().getStatus())
                .isEqualTo(HealthStatus.HEALTHY);
    }

    @Test
    void retrievesAtMost100ResultsForTheRequestedTenantAndService() {
        UUID tenant = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        var service = saveService(tenant, "history");
        var neighboringService = saveService(other, "history");
        var config = configs.saveAndFlush(new HealthCheckConfig(tenant, service.getId(), ENDPOINT));
        var neighboringConfig = configs.saveAndFlush(new HealthCheckConfig(other, neighboringService.getId(), ENDPOINT));
        results.saveAllAndFlush(IntStream.range(0, 105)
                .mapToObj(index -> success(tenant, service.getId(), config.getId(), CHECKED_AT.plusSeconds(index)))
                .toList());
        results.saveAndFlush(success(other, neighboringService.getId(), neighboringConfig.getId(), CHECKED_AT.plusSeconds(120)));

        assertThat(results.findTop100ByOrganizationIdAndServiceIdOrderByCheckedAtDescIdDesc(tenant, service.getId()))
                .extracting(HealthCheckResult::getCheckedAt)
                .containsExactlyElementsOf(IntStream.range(0, 100).mapToObj(i -> CHECKED_AT.plusSeconds(104 - i)).toList());
    }

    @Test
    void retrievesOnlyEnabledDueConfigurationsInTimeOrderWithABatchLimit() {
        UUID tenant = UUID.randomUUID();
        var later = saveScheduledConfig(tenant, "later", CHECKED_AT, true);
        var first = saveScheduledConfig(UUID.randomUUID(), "first", CHECKED_AT.minusSeconds(30), true);
        saveScheduledConfig(tenant, "future", CHECKED_AT.plusSeconds(1), true);
        saveScheduledConfig(tenant, "paused", CHECKED_AT.minusSeconds(100), false);
        saveScheduledConfig(tenant, "unscheduled", null, true);

        assertThat(configs.findTop100ByEnabledTrueAndNextCheckAtLessThanEqualOrderByNextCheckAtAscIdAsc(CHECKED_AT))
                .extracting(HealthCheckConfig::getId).containsExactly(first.getId(), later.getId());

        jdbc.update("""
                with batch as (
                    insert into services (id, organization_id, name, slug, environment, service_type, created_by)
                    select gen_random_uuid(), ?, 'Due service', 'batch-' || n, 'TEST', 'HTTP_API', ?
                    from generate_series(1, 100) n returning id, organization_id
                )
                insert into health_check_configs (id, organization_id, service_id, endpoint_url, next_check_at)
                select gen_random_uuid(), organization_id, id, ?, ? from batch
                """, tenant, UUID.randomUUID(), ENDPOINT, java.sql.Timestamp.from(CHECKED_AT.minusSeconds(60)));

        assertThat(configs.findTop100ByEnabledTrueAndNextCheckAtLessThanEqualOrderByNextCheckAtAscIdAsc(CHECKED_AT))
                .hasSize(100).allSatisfy(config -> assertThat(config.getNextCheckAt()).isEqualTo(CHECKED_AT.minusSeconds(60)));
    }

    private MonitoredService saveService(UUID tenant, String slug) {
        return services.saveAndFlush(new MonitoredService(tenant, "Public API", slug, null,
                ServiceEnvironment.PRODUCTION, ServiceType.HTTP_API, null, UUID.randomUUID()));
    }

    private HealthCheckConfig saveScheduledConfig(UUID tenant, String slug, Instant dueAt, boolean enabled) {
        var service = saveService(tenant, slug);
        var config = new HealthCheckConfig(tenant, service.getId(), ENDPOINT);
        config.setNextCheckAt(dueAt);
        config.setEnabled(enabled);
        return configs.saveAndFlush(config);
    }

    private HealthCheckResult success(UUID tenant, UUID service, UUID config, Instant checkedAt) {
        return new HealthCheckResult(tenant, service, config, true, 200, 42L, null, null, checkedAt);
    }

    private void expectConstraint(String sqlState, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(DataIntegrityViolationException.class).hasRootCauseInstanceOf(SQLException.class)
                .rootCause().isInstanceOfSatisfying(SQLException.class, error -> assertThat(error.getSQLState()).isEqualTo(sqlState));
    }
}
