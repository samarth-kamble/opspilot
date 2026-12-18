package com.opspilot.monitoring.healthcheck.observation;

import com.opspilot.monitoring.healthtransition.HealthTransitionCapture;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.opspilot.monitoring.healthcheck.entity.HealthCheckConfig;
import com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome;
import com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome.ErrorCategory;
import com.opspilot.monitoring.healthcheck.repository.HealthCheckConfigRepository;
import com.opspilot.monitoring.healthcheck.repository.HealthCheckResultRepository;
import com.opspilot.monitoring.healthcheck.scheduling.HealthCheckLeases;
import com.opspilot.monitoring.healthcheck.scheduling.HealthCheckLeases.Claim;
import com.opspilot.monitoring.healthstate.domain.HealthStateMachine;
import com.opspilot.monitoring.healthstate.entity.ServiceHealthState;
import com.opspilot.monitoring.healthstate.enums.HealthStatus;
import com.opspilot.monitoring.healthstate.repository.ServiceHealthStateRepository;
import com.opspilot.monitoring.service.repository.MonitoredServiceRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.opspilot.monitoring.healthcheck.observation.ObservationProcessingResult.RejectionReason.*;

@Service
public class ApplyHealthCheckObservation {
    private final MonitoredServiceRepository services;
    private final HealthCheckConfigRepository configurations;
    private final ServiceHealthStateRepository states;
    private final HealthCheckResultRepository results;
    private final JdbcClient jdbc;
    private final HealthCheckLeases leases;
    private final HealthTransitionCapture transitions;
    private final boolean schedulingEnabled;

    public ApplyHealthCheckObservation(MonitoredServiceRepository services, HealthCheckConfigRepository configurations,
            ServiceHealthStateRepository states, HealthCheckResultRepository results, JdbcClient jdbc,
            HealthCheckLeases leases, HealthTransitionCapture transitions, @Value("${monitoring.scheduler.enabled:false}") boolean schedulingEnabled) {
        this.services = services;
        this.configurations = configurations;
        this.states = states;
        this.results = results;
        this.jdbc = jdbc;
        this.leases = leases;
        this.transitions = transitions;
        this.schedulingEnabled = schedulingEnabled;
    }

    @Transactional
    public ObservationProcessingResult apply(HealthCheckObservation observation) {
        return apply(observation, null);
    }

    @Transactional(timeout = 5)
    public ObservationProcessingResult complete(Claim claim, HealthCheckOutcome outcome) {
        // The database claim time orders scheduled observations across worker clocks.
        var ordered = new HealthCheckOutcome(outcome.kind(), outcome.statusCode(), outcome.responseTimeMs(),
                outcome.errorCategory(), outcome.errorMessage(), claim.claimedAt());
        return apply(new HealthCheckObservation(claim.executionId(), claim.organizationId(), claim.serviceId(),
                claim.configurationId(), claim.revision(), ordered), claim);
    }

    private ObservationProcessingResult apply(HealthCheckObservation observation, Claim claim) {
        UUID tenant = observation.organizationId();
        UUID serviceId = observation.serviceId();
        // Management also locks the service before reading or changing configuration and state.
        var service = services.lockByTenantAndId(tenant, serviceId).orElse(null);
        if (service == null) return result(observation, RESOURCE_MISMATCH, null, null);

        var config = configurations.findByOrganizationIdAndServiceId(tenant, serviceId).orElse(null);
        if (config == null || !config.getId().equals(observation.configurationId())) {
            return result(observation, RESOURCE_MISMATCH, null, null);
        }
        var state = states.findByOrganizationIdAndServiceId(tenant, serviceId).orElse(null);
        HealthStatus previous = state != null ? state.getStatus() : initialStatus(service.isActive(), config.isEnabled());

        if (!service.isActive()) return result(observation, INACTIVE, previous, previous);
        if (!config.isEnabled() || previous == HealthStatus.PAUSED) return result(observation, PAUSED, previous, previous);
        if (config.getRevision() != observation.configurationRevision()) {
            return result(observation, STALE_REVISION, previous, previous);
        }
        boolean authorized = claim == null
                ? !schedulingEnabled && !leases.hasBeenClaimed(config.getId())
                : leases.owns(claim);
        if (!authorized) {
            return result(observation, STALE_LEASE, previous, previous);
        }

        var processing = persistObservation(observation, config, state, previous);
        transitions.capture(observation, processing);
        if (claim != null) leases.finish(claim);
        return processing;
    }

    private ObservationProcessingResult persistObservation(HealthCheckObservation observation, HealthCheckConfig config,
            ServiceHealthState state, HealthStatus previous) {
        if (results.existsByExecutionId(observation.executionId())) {
            return result(observation, DUPLICATE, previous, previous);
        }

        Instant checkedAt = observation.outcome().checkedAt();
        if (state != null && state.getLastObservationAt() != null && !checkedAt.isAfter(state.getLastObservationAt())) {
            return result(observation, OUT_OF_ORDER, previous, previous);
        }
        if (!insert(observation)) return result(observation, DUPLICATE, previous, previous);

        if (state == null) state = new ServiceHealthState(observation.organizationId(), observation.serviceId());
        var next = HealthStateMachine.apply(state.snapshot(), observation.outcome(),
                config.getFailureThreshold(), config.getRecoveryThreshold());
        state.recordObservation(next, checkedAt);
        states.saveAndFlush(state);
        return result(observation, null, previous, next.status());
    }

    private boolean insert(HealthCheckObservation observation) {
        var outcome = observation.outcome();
        var category = outcome.errorCategory();
        // Only the execution ID conflict is ignored. Other constraint failures abort the transaction.
        return jdbc.sql("""
                insert into health_check_results (id, execution_id, organization_id, service_id, health_check_config_id,
                    configuration_revision, outcome_kind, is_success, status_code, response_time_ms, error_type, error_message, checked_at)
                values (:id, :execution, :tenant, :service, :config, :revision, :kind, :success, :status, :elapsed, :error, :message, :checked)
                on conflict (execution_id) do nothing
                """)
                .param("id", UUID.randomUUID())
                .param("execution", observation.executionId())
                .param("tenant", observation.organizationId())
                .param("service", observation.serviceId())
                .param("config", observation.configurationId())
                .param("revision", observation.configurationRevision())
                .param("kind", outcome.kind().name())
                .param("success", outcome.success())
                .param("status", outcome.statusCode(), Types.INTEGER)
                .param("elapsed", outcome.responseTimeMs())
                .param("error", category == null ? null : category.name(), Types.VARCHAR)
                .param("message", category == null ? null : safeMessage(category), Types.VARCHAR)
                .param("checked", OffsetDateTime.ofInstant(outcome.checkedAt(), ZoneOffset.UTC))
                .update() == 1;
    }

    private static String safeMessage(ErrorCategory category) {
        return switch (category) {
            case TIMEOUT -> "Health check deadline exceeded.";
            case CONNECTION_FAILURE -> "Health check connection failed.";
            case DNS_FAILURE -> "Health check hostname could not be resolved.";
            case HTTP_ERROR -> "Health check response was unsuccessful.";
            case TLS_ERROR -> "Health check TLS validation failed.";
            case SECURITY_BLOCKED -> "Health check destination is blocked.";
            case INVALID_CONFIGURATION -> "Health check configuration is invalid.";
            case CAPACITY_EXCEEDED -> "Health check capacity is exhausted.";
            case INTERNAL_ERROR -> "Health check could not be executed.";
        };
    }

    private static HealthStatus initialStatus(boolean active, boolean enabled) {
        return active && enabled ? HealthStatus.UNKNOWN : HealthStatus.PAUSED;
    }

    private static ObservationProcessingResult result(HealthCheckObservation observation,
            ObservationProcessingResult.RejectionReason rejection, HealthStatus previous, HealthStatus current) {
        return new ObservationProcessingResult(observation.executionId(), observation.outcome().checkedAt(),
                rejection == null, rejection, previous, current);
    }
}
