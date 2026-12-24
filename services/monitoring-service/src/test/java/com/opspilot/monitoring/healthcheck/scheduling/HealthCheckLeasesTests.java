package com.opspilot.monitoring.healthcheck.scheduling;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.opspilot.monitoring.healthcheck.entity.HealthCheckConfig;
import com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome;
import com.opspilot.monitoring.healthcheck.execution.HttpHealthCheckExecutor;
import com.opspilot.monitoring.healthcheck.observation.ApplyHealthCheckObservation;
import com.opspilot.monitoring.healthcheck.observation.HealthCheckObservation;
import com.opspilot.monitoring.healthcheck.repository.HealthCheckConfigRepository;
import com.opspilot.monitoring.healthcheck.repository.HealthCheckResultRepository;
import com.opspilot.monitoring.healthcheck.scheduling.HealthCheckLeases.Claim;
import com.opspilot.monitoring.healthstate.entity.ServiceHealthState;
import com.opspilot.monitoring.healthstate.repository.ServiceHealthStateRepository;
import com.opspilot.monitoring.service.api.ServiceContracts.ConfigurationInput;
import com.opspilot.monitoring.service.entity.MonitoredService;
import com.opspilot.monitoring.service.enums.ServiceEnvironment;
import com.opspilot.monitoring.service.enums.ServiceType;
import com.opspilot.monitoring.service.management.ServiceManagement;
import com.opspilot.monitoring.service.repository.MonitoredServiceRepository;
import com.opspilot.monitoring.support.MonitoringPostgresTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import reactor.core.publisher.Sinks;

import static com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome.Kind.SUCCESS;
import static com.opspilot.monitoring.healthcheck.observation.ObservationProcessingResult.RejectionReason.*;
import static com.opspilot.monitoring.healthstate.enums.HealthStatus.HEALTHY;
import static com.opspilot.monitoring.healthstate.enums.HealthStatus.UNKNOWN;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HealthCheckLeasesTests extends MonitoringPostgresTest {
    private static final Instant DUE = Instant.parse("2020-01-01T00:00:00Z");
    private static final UUID OWNER = UUID.randomUUID();

    @DynamicPropertySource
    static void schedulerDatabase(DynamicPropertyRegistry registry) {
        useIsolatedSchema(registry, "scheduler_leases");
    }

    @Autowired private HealthCheckLeases leases;
    @Autowired private ApplyHealthCheckObservation observations;
    @Autowired private MonitoredServiceRepository services;
    @Autowired private HealthCheckConfigRepository configs;
    @Autowired private ServiceHealthStateRepository states;
    @Autowired private HealthCheckResultRepository history;
    @Autowired private ServiceManagement management;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ApplicationContext context;

    @BeforeEach
    void clearTestSchema() {
        jdbc.execute("truncate alert_outbox, webhook_deliveries, webhook_conditions, alert_integrations, alert_occurrences, alerts, health_transition_events, health_check_results, service_health_states, health_check_configs, services");
    }

    @Test
    void schedulerDefaultsToDisabled() {
        assertThat(context.getBeansOfType(HealthCheckScheduler.class)).isEmpty();
    }

    @Test
    void onlyClaimsDueEnabledActiveChecksUpToAvailableCapacity() {
        var first = fixture(true, true, DUE);
        var second = fixture(true, true, DUE.plusSeconds(1));
        fixture(true, true, Instant.parse("2090-01-01T00:00:00Z"));
        fixture(true, true, null);
        fixture(true, false, DUE);
        fixture(false, true, DUE);

        assertThat(leases.claim(OWNER, 1)).singleElement().satisfies(claim -> {
            assertThat(claim.configurationId()).isEqualTo(first.getId());
            assertThat(claim.request().endpointUrl()).isEqualTo(first.getEndpointUrl());
            assertThat(claim.dueAt()).isEqualTo(DUE);
            assertThat(claim.reclaimed()).isFalse();
        });
        assertThat(leases.claim(OWNER, 1)).extracting(Claim::configurationId).containsExactly(second.getId());
        assertThat(leases.claim(OWNER, 1)).isEmpty();
    }

    @Test
    void independentOwnersClaimDistinctJobsConcurrently() throws Exception {
        for (int i = 0; i < 4; i++) fixture(true, true, DUE.plusSeconds(i));
        UUID otherOwner = UUID.randomUUID();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var left = executor.submit(() -> {
                start.await();
                return leases.claim(OWNER, 2);
            });
            var right = executor.submit(() -> {
                start.await();
                return leases.claim(otherOwner, 2);
            });
            start.countDown();
            List<Claim> leftClaims = left.get(10, TimeUnit.SECONDS);
            List<Claim> rightClaims = right.get(10, TimeUnit.SECONDS);
            assertThat(leftClaims).hasSize(2).extracting(Claim::owner).containsOnly(OWNER);
            assertThat(rightClaims).hasSize(2).extracting(Claim::owner).containsOnly(otherOwner);
            assertThat(leftClaims).extracting(Claim::configurationId)
                    .doesNotContainAnyElementsOf(rightClaims.stream().map(Claim::configurationId).toList());
            assertThat(leases.claim(OWNER, 1)).isEmpty();
        }
    }

    @Test
    void twoSchedulerInstancesShareCapacityThroughTheDatabase() throws Exception {
        var first = fixture(true, true, DUE);
        var second = fixture(true, true, DUE.plusSeconds(1));
        var unclaimed = fixture(true, true, DUE.plusSeconds(2));
        var http = mock(HttpHealthCheckExecutor.class);
        var outcome = Sinks.<HealthCheckOutcome>one();
        when(http.execute(any())).thenReturn(outcome.asMono());
        var left = new HealthCheckScheduler(leases, http, observations, new SimpleMeterRegistry(), 1, 100, 30, 10, 1000);
        var right = new HealthCheckScheduler(leases, http, observations, new SimpleMeterRegistry(), 1, 100, 30, 10, 1000);
        left.start();
        right.start();
        try (var callers = Executors.newFixedThreadPool(2)) {
            var leftPoll = callers.submit(left::poll);
            var rightPoll = callers.submit(right::poll);
            leftPoll.get(8, TimeUnit.SECONDS);
            rightPoll.get(8, TimeUnit.SECONDS);
            left.poll();
            right.poll();
            assertThat(jdbc.queryForList("select lease_owner from health_check_configs where lease_owner is not null",
                    UUID.class)).hasSize(2).doesNotHaveDuplicates();
            assertThat(activeExecution(first)).isNotNull();
            assertThat(activeExecution(second)).isNotNull();
            assertThat(activeExecution(unclaimed)).isNull();
            outcome.emitValue(success(), Sinks.EmitFailureHandler.FAIL_FAST);
            await().atMost(Duration.ofSeconds(5)).until(() -> history.count() == 2);
        } finally {
            outcome.tryEmitEmpty();
            left.stop();
            right.stop();
        }
    }

    @Test
    void exhaustedFenceNeverWrapsOrBlocksOtherDueWork() {
        var exhausted = fixture(true, true, DUE);
        var available = fixture(true, true, DUE.plusSeconds(1));
        jdbc.update("update health_check_configs set fencing_token = ? where id = ?", Long.MAX_VALUE, exhausted.getId());
        assertThat(leases.claim(OWNER, 2)).extracting(Claim::configurationId).containsExactly(available.getId());
        assertThat(activeExecution(exhausted)).isNull();
    }

    @Test
    void expiredLeaseCanBeReclaimedAndNeitherOldNorWrongFenceCanComplete() {
        var config = fixture(true, true, DUE);
        var old = claim();
        expire(config);
        assertThat(observations.complete(old, success()).rejectionReason()).isEqualTo(STALE_LEASE);

        var replacement = leases.claim(UUID.randomUUID(), 1).getFirst();
        assertThat(replacement.reclaimed()).isTrue();
        assertThat(replacement.fence()).isEqualTo(old.fence() + 1);
        assertThat(replacement.executionId()).isNotEqualTo(old.executionId());
        assertThat(observations.complete(old, success()).rejectionReason()).isEqualTo(STALE_LEASE);
        var wrongFence = new Claim(replacement.organizationId(), replacement.serviceId(), replacement.configurationId(),
                replacement.revision(), replacement.owner(), replacement.executionId(), old.fence(),
                replacement.claimedAt(), replacement.dueAt(), false, replacement.request());
        assertThat(observations.complete(wrongFence, success()).rejectionReason()).isEqualTo(STALE_LEASE);
        assertThat(activeExecution(config)).isEqualTo(replacement.executionId());
        assertThat(observations.complete(replacement, success()).accepted()).isTrue();
    }

    @Test
    void completionPersistsHistoryAndStateAndReschedulesOnceFromDatabaseCompletion() {
        var config = fixture(true, true, DUE);
        var claimed = claim();
        var bypass = new HealthCheckObservation(claimed.executionId(), claimed.organizationId(), claimed.serviceId(),
                claimed.configurationId(), claimed.revision(), success());
        assertThat(observations.apply(bypass).rejectionReason()).isEqualTo(STALE_LEASE);

        Instant before = databaseNow();
        var completion = observations.complete(claimed, success());
        Instant after = databaseNow();
        assertThat(completion.accepted()).isTrue();
        assertThat(completion.checkedAt()).isEqualTo(claimed.claimedAt());
        assertThat(history.existsByExecutionId(claimed.executionId())).isTrue();
        assertThat(state(config).getStatus()).isEqualTo(HEALTHY);
        assertThat(activeExecution(config)).isNull();
        Instant next = configs.findById(config.getId()).orElseThrow().getNextCheckAt();
        assertThat(next).isBetween(before.plusSeconds(config.getIntervalSeconds()),
                after.plusSeconds(config.getIntervalSeconds()));
        assertThat(observations.complete(claimed, success()).rejectionReason()).isEqualTo(STALE_LEASE);
        assertThat(observations.apply(bypass).rejectionReason()).isEqualTo(STALE_LEASE);
        assertThat(state(config).getConsecutiveSuccesses()).isEqualTo(1);
        assertThat(configs.findById(config.getId()).orElseThrow().getNextCheckAt()).isEqualTo(next);
    }

    @Test
    void configurationChangesInvalidateLeaseButIdempotentRequestsPreserveIt() {
        var config = fixture(true, true, DUE);
        UUID tenant = config.getOrganizationId();
        UUID service = config.getServiceId();
        var original = claim();
        management.resume(tenant, service);
        management.configure(tenant, service, new ConfigurationInput(null, null, null, null, null, null, null, null));
        assertThat(activeExecution(config)).isEqualTo(original.executionId());

        management.configure(tenant, service, new ConfigurationInput(
                "https://updated.example.test/check", null, null, null, null, null, null, null));
        assertThat(activeExecution(config)).isNull();
        assertThat(observations.complete(original, success()).rejectionReason()).isEqualTo(STALE_REVISION);
        var updated = claim();
        assertThat(updated.request().endpointUrl()).isEqualTo("https://updated.example.test/check");
        management.pause(tenant, service);
        management.pause(tenant, service);
        assertThat(activeExecution(config)).isNull();
        assertThat(observations.complete(updated, success()).rejectionReason()).isEqualTo(PAUSED);
        management.resume(tenant, service);
        var resumed = claim();
        assertThat(resumed.fence()).isEqualTo(updated.fence() + 1);
        assertThat(observations.complete(updated, success()).rejectionReason()).isEqualTo(STALE_REVISION);
        assertThat(activeExecution(config)).isEqualTo(resumed.executionId());
        management.deactivate(tenant, service);
        assertThat(activeExecution(config)).isNull();
        assertThat(observations.complete(resumed, success()).rejectionReason()).isEqualTo(INACTIVE);
        assertThat(history.count()).isZero();
    }

    @Test
    void leaseWriteFailureRollsBackHistoryAndStateAndAllowsRecovery() {
        var config = fixture(true, true, DUE);
        var original = claim();
        jdbc.execute("""
                alter table health_check_configs add constraint test_fail_completion
                check (id <> '%s' or active_execution_id is not null) not valid
                """.formatted(config.getId()));
        try {
            assertThatThrownBy(() -> observations.complete(original, success()))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(activeExecution(config)).isEqualTo(original.executionId());
            assertThat(history.existsByExecutionId(original.executionId())).isFalse();
            assertThat(state(config).getStatus()).isEqualTo(UNKNOWN);
        } finally {
            jdbc.execute("alter table health_check_configs drop constraint test_fail_completion");
        }
        expire(config);
        var recovered = claim();
        assertThat(recovered.reclaimed()).isTrue();
        assertThat(observations.complete(recovered, success()).accepted()).isTrue();
    }

    @Test
    void retentionDeletesOnlyOneBoundedBatchAndKeepsTheFenceAfterHistoryIsGone() {
        var config = fixture(true, true, DUE);
        var original = claim();
        assertThat(observations.complete(original, success()).accepted()).isTrue();
        jdbc.update("update health_check_results set checked_at = clock_timestamp() - interval '40 days'");
        insertLegacyResult(config, 41);
        insertLegacyResult(config, 2);
        assertThat(leases.prune(Duration.ofDays(30), 1)).isEqualTo(1);
        assertThat(history.count()).isEqualTo(2);
        assertThat(history.existsByExecutionId(original.executionId())).isTrue();
        assertThat(leases.prune(Duration.ofDays(30), 1)).isEqualTo(1);
        assertThat(history.existsByExecutionId(original.executionId())).isFalse();
        assertThat(observations.complete(original, success()).rejectionReason()).isEqualTo(STALE_LEASE);
        assertThat(leases.prune(Duration.ofDays(30), 1)).isZero();
        assertThat(history.count()).isEqualTo(1);
        assertThat(state(config).getStatus()).isEqualTo(HEALTHY);
        assertThat(configs.findById(config.getId())).isPresent();
    }

    @Test
    void transitionConstraintFailureRollsBackObservationStateLeaseAndSchedule() {
        var config = fixture(true, true, DUE);
        jdbc.update("update health_check_configs set failure_threshold = 1 where id = ?", config.getId());
        var original = claim();
        var failure = new HealthCheckOutcome(HealthCheckOutcome.Kind.TARGET_FAILURE, 503, 2,
                HealthCheckOutcome.ErrorCategory.HTTP_ERROR, null, Instant.now());
        jdbc.execute("alter table health_transition_events add constraint test_block_transition check (false)");
        try {
            assertThatThrownBy(() -> observations.complete(original, failure)).hasRootCauseInstanceOf(java.sql.SQLException.class).hasStackTraceContaining("test_block_transition");
            assertThat(activeExecution(config)).isEqualTo(original.executionId());
            assertThat(configs.findById(config.getId()).orElseThrow().getNextCheckAt()).isEqualTo(DUE);
            assertThat(history.count()).isZero();
            assertThat(state(config).getStatus()).isEqualTo(UNKNOWN);
        } finally {
            jdbc.execute("alter table health_transition_events drop constraint test_block_transition");
        }
        expire(config);
        var replacement = claim();
        assertThat(observations.complete(original, failure).rejectionReason()).isEqualTo(STALE_LEASE);
        assertThat(observations.complete(replacement, failure).accepted()).isTrue();
        assertThat(jdbc.queryForList("select execution_id from health_transition_events", UUID.class))
                .containsExactly(replacement.executionId());
        assertThat(activeExecution(config)).isNull();
        assertThat(configs.findById(config.getId()).orElseThrow().getNextCheckAt()).isAfter(replacement.claimedAt());
    }

    private HealthCheckConfig fixture(boolean active, boolean enabled, Instant due) {
        var service = new MonitoredService(UUID.randomUUID(), "Probe", "probe", null,
                ServiceEnvironment.TEST, ServiceType.HTTP_API, null, UUID.randomUUID());
        service.setActive(active);
        services.saveAndFlush(service);
        states.saveAndFlush(new ServiceHealthState(service.getOrganizationId(), service.getId()));
        var config = new HealthCheckConfig(service.getOrganizationId(), service.getId(), "https://probe.example.test/check");
        config.setEnabled(enabled);
        config.setNextCheckAt(due);
        return configs.saveAndFlush(config);
    }

    private Claim claim() {
        return leases.claim(OWNER, 1).getFirst();
    }

    private UUID activeExecution(HealthCheckConfig config) {
        return jdbc.queryForObject("select active_execution_id from health_check_configs where id = ?", UUID.class,
                config.getId());
    }

    private void expire(HealthCheckConfig config) {
        jdbc.update("update health_check_configs set lease_expires_at = clock_timestamp() - interval '1 second' where id = ?",
                config.getId());
    }

    private Instant databaseNow() {
        return jdbc.queryForObject("select clock_timestamp()", OffsetDateTime.class).toInstant();
    }

    private ServiceHealthState state(HealthCheckConfig config) {
        return states.findByOrganizationIdAndServiceId(config.getOrganizationId(), config.getServiceId()).orElseThrow();
    }

    private void insertLegacyResult(HealthCheckConfig config, int ageDays) {
        jdbc.update("""
                insert into health_check_results(id, organization_id, service_id, health_check_config_id, is_success, checked_at)
                values (?, ?, ?, ?, true, clock_timestamp() - make_interval(days => ?))
                """, UUID.randomUUID(), config.getOrganizationId(), config.getServiceId(), config.getId(), ageDays);
    }

    private static HealthCheckOutcome success() {
        return new HealthCheckOutcome(SUCCESS, 200, 7, null, null, Instant.now());
    }
}
