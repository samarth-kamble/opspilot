package com.opspilot.monitoring;

import com.opspilot.monitoring.healthtransition.repository.HealthTransitionEventRepository;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.opspilot.monitoring.healthcheck.entity.HealthCheckConfig;
import com.opspilot.monitoring.healthcheck.entity.HealthCheckResult;
import com.opspilot.monitoring.healthcheck.enums.HealthCheckErrorType;
import com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome;
import com.opspilot.monitoring.healthcheck.observation.ApplyHealthCheckObservation;
import com.opspilot.monitoring.healthcheck.observation.HealthCheckObservation;
import com.opspilot.monitoring.healthcheck.repository.HealthCheckConfigRepository;
import com.opspilot.monitoring.healthcheck.repository.HealthCheckResultRepository;
import com.opspilot.monitoring.healthstate.entity.ServiceHealthState;
import com.opspilot.monitoring.healthstate.enums.HealthStatus;
import com.opspilot.monitoring.healthstate.repository.ServiceHealthStateRepository;
import com.opspilot.monitoring.service.api.ServiceContracts.ConfigurationInput;
import com.opspilot.monitoring.service.entity.MonitoredService;
import com.opspilot.monitoring.service.enums.ServiceEnvironment;
import com.opspilot.monitoring.service.enums.ServiceType;
import com.opspilot.monitoring.service.management.ServiceManagement;
import com.opspilot.monitoring.service.repository.MonitoredServiceRepository;
import com.opspilot.monitoring.support.MonitoringPostgresTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import static com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome.ErrorCategory.*;
import static com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome.Kind.*;
import static com.opspilot.monitoring.healthcheck.observation.ObservationProcessingResult.RejectionReason.*;
import static com.opspilot.monitoring.healthstate.enums.HealthStatus.DEGRADED;
import static com.opspilot.monitoring.healthstate.enums.HealthStatus.HEALTHY;
import static com.opspilot.monitoring.healthstate.enums.HealthStatus.UNKNOWN;
import static org.assertj.core.api.Assertions.*;

class MonitoringObservationTests extends MonitoringPostgresTest {
    private static final Instant START = Instant.parse("2040-01-01T00:00:00Z");

    @Autowired private HealthTransitionEventRepository transitions;
    @Autowired private TransactionTemplate transaction;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MonitoredServiceRepository services;
    @Autowired private HealthCheckConfigRepository configs;
    @Autowired private ServiceHealthStateRepository states;
    @Autowired private HealthCheckResultRepository results;
    @Autowired private ApplyHealthCheckObservation observations;
    @Autowired private ServiceManagement management;

    @Test
    void commitsTargetStateAndDiagnosticHistoryWithDistinctOutcomes() {
        var config = fixture();
        var success = observation(config, 1, 1);
        var applied = observations.apply(success);
        assertThat(applied.accepted()).isTrue();
        assertThat(applied.transitioned()).isTrue();
        assertThat(applied.previousStatus()).isEqualTo(UNKNOWN);
        assertThat(applied.currentStatus()).isEqualTo(HEALTHY);
        assertThat(applied.executionId()).isEqualTo(success.executionId());
        assertThat(applied.checkedAt()).isEqualTo(START.plusSeconds(1));

        var failure = new HealthCheckOutcome(TARGET_FAILURE, 503, 11, HTTP_ERROR, null, START.plusSeconds(2));
        assertThat(observations.apply(observation(config, failure)).currentStatus()).isEqualTo(DEGRADED);
        var afterFailure = state(config).snapshot();
        var internal = new HealthCheckOutcome(INTERNAL_FAILURE, null, 0, CAPACITY_EXCEEDED,
                "raw internal detail", START.plusSeconds(3));
        var blocked = new HealthCheckOutcome(SECURITY_REJECTED, null, 0, SECURITY_BLOCKED,
                "raw blocked endpoint", START.plusSeconds(4));
        assertThat(observations.apply(observation(config, internal)).transitioned()).isFalse();
        assertThat(observations.apply(observation(config, blocked)).accepted()).isTrue();
        assertThat(state(config).snapshot()).isEqualTo(afterFailure);
        assertThat(state(config).getLastObservationAt()).isEqualTo(START.plusSeconds(4));

        assertNoTransitions(config);
        var history = management.history(config.getOrganizationId(), config.getServiceId(),
                START, START.plusSeconds(5), 0, 4);
        assertThat(history.items()).extracting(item -> item.outcomeKind())
                .containsExactly(SECURITY_REJECTED, INTERNAL_FAILURE, TARGET_FAILURE, SUCCESS);
        assertThat(history.items()).extracting(item -> item.success()).containsExactly(false, false, false, true);
        assertThat(history.items()).extracting(item -> item.configurationRevision()).containsOnly(1L);
        assertThat(history.items().getLast().executionId()).isEqualTo(success.executionId());
        assertThat(jdbc.queryForList("select error_message from health_check_results where service_id = ? and error_message is not null",
                String.class, config.getServiceId())).noneMatch(message -> message.contains("raw"));
    }

    @Test
    void rejectsDuplicateOutOfOrderAndTiedObservations() {
        var config = fixture();
        var first = observation(config, 1, 2);
        assertThat(observations.apply(first).accepted()).isTrue();
        assertThat(observations.apply(first).rejectionReason()).isEqualTo(DUPLICATE);
        assertThat(observations.apply(observation(config, 1, 1)).rejectionReason()).isEqualTo(OUT_OF_ORDER);
        assertThat(observations.apply(observation(config, 1, 2)).rejectionReason()).isEqualTo(OUT_OF_ORDER);
        assertThat(state(config).snapshot().successes()).isEqualTo(1);
        assertThat(historySize(config)).isEqualTo(1);
    }

    @Test
    void concurrentDuplicateExecutionAcrossServicesCommitsOnce() throws Exception {
        var first = fixture();
        var second = fixture();
        var execution = observation(first, 1, 1);
        var duplicate = new HealthCheckObservation(execution.executionId(), second.getOrganizationId(),
                second.getServiceId(), second.getId(), 1, execution.outcome());
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var firstResult = pool.submit(() -> {
                start.await();
                return observations.apply(execution);
            });
            var secondResult = pool.submit(() -> {
                start.await();
                return observations.apply(duplicate);
            });
            start.countDown();
            var left = firstResult.get(10, TimeUnit.SECONDS);
            var right = secondResult.get(10, TimeUnit.SECONDS);
            assertThat(left.accepted()).isNotEqualTo(right.accepted());
            assertThat(left.accepted() ? right.rejectionReason() : left.rejectionReason()).isEqualTo(DUPLICATE);
        }
        assertThat(historySize(first) + historySize(second)).isEqualTo(1);
        assertThat(state(first).snapshot().successes() + state(second).snapshot().successes()).isEqualTo(1);
    }

    @Test
    void stateWriteFailureRollsBackHistoryInsert() {
        var config = fixture();
        var observation = observation(config, 1, 1);
        jdbc.execute("""
                alter table service_health_states add constraint test_observation_state_failure
                check (service_id <> '%s' or status <> 'HEALTHY') not valid
                """.formatted(config.getServiceId()));
        try {
            assertThatThrownBy(() -> observations.apply(observation)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(results.existsByExecutionId(observation.executionId())).isFalse();
            assertThat(state(config).getStatus()).isEqualTo(UNKNOWN);
        } finally {
            jdbc.execute("alter table service_health_states drop constraint test_observation_state_failure");
        }
        assertThat(observations.apply(observation).accepted()).isTrue();
    }

    @Test
    void rejectsWrongTenantAndMismatchedConfiguration() {
        var config = fixture();
        var execution = observation(config, 1, 1);
        var wrongTenant = new HealthCheckObservation(execution.executionId(), UUID.randomUUID(),
                config.getServiceId(), config.getId(), 1, execution.outcome());
        var wrongConfig = new HealthCheckObservation(execution.executionId(), config.getOrganizationId(),
                config.getServiceId(), fixture().getId(), 1, execution.outcome());
        for (var invalid : new HealthCheckObservation[] { wrongTenant, wrongConfig }) {
            var reply = observations.apply(invalid);
            assertThat(reply.rejectionReason()).isEqualTo(RESOURCE_MISMATCH);
            assertThat(reply.currentStatus()).isNull();
        }
        assertNoTransitions(config);
        assertThat(historySize(config)).isZero();
        assertThat(state(config).getStatus()).isEqualTo(UNKNOWN);
    }

    @Test
    void pauseResumeAndDeactivationFenceInFlightObservations() {
        var config = fixture();
        var tenant = config.getOrganizationId();
        var service = config.getServiceId();
        var inFlight = observation(config, 1, 1);

        management.pause(tenant, service);
        management.pause(tenant, service);
        assertThat(revision(config)).isEqualTo(2);
        assertThat(observations.apply(inFlight).rejectionReason()).isEqualTo(PAUSED);
        management.resume(tenant, service);
        management.resume(tenant, service);
        assertThat(revision(config)).isEqualTo(3);
        assertThat(observations.apply(inFlight).rejectionReason()).isEqualTo(STALE_REVISION);

        var nextFlight = observation(config, 3, 2);
        management.deactivate(tenant, service);
        management.deactivate(tenant, service);
        assertThat(revision(config)).isEqualTo(4);
        assertThat(observations.apply(nextFlight).rejectionReason()).isEqualTo(INACTIVE);
        assertThat(state(config).getStatus()).isEqualTo(HealthStatus.PAUSED);
        assertThat(jdbc.queryForList("select event_type from health_transition_events where service_id=? order by event_sequence",
                String.class, service)).containsExactly("MONITORING_PAUSED","MONITORING_RESUMED","SERVICE_DEACTIVATED");
        assertThat(historySize(config)).isZero();
    }

    @Test
    void meaningfulConfigurationUpdateFencesOldRevisionAndAllowsFreshObservations() {
        var config = fixture();
        var tenant = config.getOrganizationId();
        var service = config.getServiceId();
        var old = observation(config, 1, 2);
        management.configure(tenant, service, new ConfigurationInput(null, null, null, null, null, null, null, null));
        assertThat(revision(config)).isEqualTo(1);
        management.configure(tenant, service, new ConfigurationInput(
                "https://new.example.test/health", null, null, null, null, null, null, null));
        assertThat(revision(config)).isEqualTo(2);
        assertThat(observations.apply(old).rejectionReason()).isEqualTo(STALE_REVISION);
        assertThat(observations.apply(observation(config, 2, 3)).accepted()).isTrue();
        assertThat(historySize(config)).isEqualTo(1);
    }

    @Test
    void mapsLegacySecurityHistoryWithoutInventingAnExecutionIdOrRevision() {
        var config = fixture();
        results.saveAndFlush(new HealthCheckResult(config.getOrganizationId(), config.getServiceId(), config.getId(),
                false, null, 1L, HealthCheckErrorType.SECURITY_BLOCKED, null, START));
        var history = management.history(config.getOrganizationId(), config.getServiceId(),
                START, START.plusSeconds(1), 0, 1);
        assertThat(history.items()).singleElement().satisfies(item -> {
            assertThat(item.outcomeKind()).isEqualTo(SECURITY_REJECTED);
            assertThat(item.executionId()).isNull();
            assertThat(item.configurationRevision()).isNull();
        });
    }

    @Test
    void capturesOnlyThresholdCrossingsInServiceOrder() {
        var config = fixture();
        var failures = new boolean[]{false, false, true, false, true, true, true, true, false, false};
        for (int i = 0; i < failures.length; i++) {
            var outcome = failures[i] ? new HealthCheckOutcome(TARGET_FAILURE, 503, 1, HTTP_ERROR, null, START.plusSeconds(i))
                    : new HealthCheckOutcome(SUCCESS, 200, 1, null, null, START.plusSeconds(i));
            var observation = observation(config, outcome);
            assertThat(observations.apply(observation).accepted()).isTrue();
            assertThat(observations.apply(observation).accepted()).isFalse();
        }
        var events = transitions.findByOrganizationIdAndServiceIdOrderByEventSequenceDesc(config.getOrganizationId(),
                config.getServiceId(), org.springframework.data.domain.PageRequest.of(0, 10)).getContent();
        assertThat(events).hasSize(2);
        var down = events.getLast();
        assertThat(down.getPreviousStatus()).isEqualTo(DEGRADED);
        assertThat(down.getCurrentStatus()).isEqualTo(HealthStatus.DOWN);
        assertThat(down.getObservedAt()).isEqualTo(START.plusSeconds(6));
        assertThat(down.getConfigurationRevision()).isOne();
        assertThat(down.getHttpStatusCode()).isEqualTo(503);
        assertThat(down.getHealthCheckConfigId()).isEqualTo(config.getId());
        var recovery = events.getFirst();
        assertThat(recovery.getPreviousStatus()).isEqualTo(HealthStatus.DOWN);
        assertThat(recovery.getCurrentStatus()).isEqualTo(HEALTHY);
        assertThat(recovery.getObservedAt()).isEqualTo(START.plusSeconds(9));
        assertThat(recovery.getId()).isNotEqualTo(down.getId());
    }

    @Test
    void concurrentOutageIsInvisibleUntilCommitAndCapturedOnce() throws Exception {
        var config = fixture();
        observations.apply(observation(config, 1, 1));
        jdbc.update("update health_check_configs set failure_threshold = 1 where id = ?", config.getId());
        var outage = observation(config, new HealthCheckOutcome(TARGET_FAILURE, null, 1, TIMEOUT, null, START.plusSeconds(2)));
        var written = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> transaction.execute(status -> {
                var result = observations.apply(outage);
                assertThat(transitions.findByExecutionId(outage.executionId())).isPresent();
                written.countDown();
                try {
                    assertThat(release.await(8, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException interrupted) {
                    throw new AssertionError(interrupted);
                }
                return result;
            }));
            try {
                assertThat(written.await(8, TimeUnit.SECONDS)).isTrue();
                assertThat(transitions.findByExecutionId(outage.executionId())).isEmpty();
                var duplicate = pool.submit(() -> observations.apply(outage));
                release.countDown();
                assertThat(first.get(10, TimeUnit.SECONDS).accepted()).isTrue();
                assertThat(duplicate.get(10, TimeUnit.SECONDS).rejectionReason()).isEqualTo(DUPLICATE);
            } finally {
                release.countDown();
            }
        }
        assertThat(transitions.findByExecutionId(outage.executionId()).orElseThrow().getPreviousStatus()).isEqualTo(HEALTHY);
    }

    private HealthCheckConfig fixture() {
        UUID tenant = UUID.randomUUID();
        var service = services.saveAndFlush(new MonitoredService(tenant, "Public API", "api", null,
                ServiceEnvironment.PRODUCTION, ServiceType.HTTP_API, null, UUID.randomUUID()));
        states.saveAndFlush(new ServiceHealthState(tenant, service.getId()));
        return configs.saveAndFlush(new HealthCheckConfig(tenant, service.getId(), "https://example.test/health"));
    }

    private ServiceHealthState state(HealthCheckConfig config) {
        return states.findByOrganizationIdAndServiceId(config.getOrganizationId(), config.getServiceId()).orElseThrow();
    }

    private long revision(HealthCheckConfig config) {
        return configs.findByOrganizationIdAndServiceId(config.getOrganizationId(), config.getServiceId())
                .orElseThrow().getRevision();
    }

    private void assertNoTransitions(HealthCheckConfig config) {
        assertThat(transitions.findByOrganizationIdAndServiceIdOrderByEventSequenceDesc(config.getOrganizationId(),
                config.getServiceId(), org.springframework.data.domain.PageRequest.of(0, 1))).isEmpty();
    }

    private int historySize(HealthCheckConfig config) {
        return results.findTop100ByOrganizationIdAndServiceIdOrderByCheckedAtDescIdDesc(
                config.getOrganizationId(), config.getServiceId()).size();
    }

    private static HealthCheckObservation observation(HealthCheckConfig config, long revision, int seconds) {
        return new HealthCheckObservation(UUID.randomUUID(), config.getOrganizationId(), config.getServiceId(),
                config.getId(), revision, new HealthCheckOutcome(SUCCESS, 200, 7, null, null, START.plusSeconds(seconds)));
    }

    private static HealthCheckObservation observation(HealthCheckConfig config, HealthCheckOutcome outcome) {
        return new HealthCheckObservation(UUID.randomUUID(), config.getOrganizationId(), config.getServiceId(),
                config.getId(), config.getRevision(), outcome);
    }
}
