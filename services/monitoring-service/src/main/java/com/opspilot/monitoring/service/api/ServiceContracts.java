package com.opspilot.monitoring.service.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.opspilot.monitoring.healthcheck.entity.HealthCheckConfig;
import com.opspilot.monitoring.healthcheck.entity.HealthCheckResult;
import com.opspilot.monitoring.healthcheck.enums.HealthCheckErrorType;
import com.opspilot.monitoring.healthcheck.enums.HealthCheckMethod;
import com.opspilot.monitoring.healthstate.entity.ServiceHealthState;
import com.opspilot.monitoring.healthstate.enums.HealthStatus;
import com.opspilot.monitoring.service.entity.MonitoredService;
import com.opspilot.monitoring.service.enums.ServiceEnvironment;
import com.opspilot.monitoring.service.enums.ServiceType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Slice;

public final class ServiceContracts {
    private ServiceContracts() {}

    public record Registration(
            @NotBlank @Size(max = 150) String name, @NotBlank @Size(max = 100) String slug,
            @Size(max = 4000) String description, @NotNull ServiceEnvironment environment,
            @NotNull ServiceType serviceType, @Size(max = 2048) String baseUrl) {}

    public static final class Updates {
        @JsonSetter(nulls = Nulls.FAIL)
        @Size(max = 150)
        public String name;

        @JsonSetter(nulls = Nulls.FAIL)
        @Size(max = 100)
        public String slug;

        @JsonSetter(nulls = Nulls.FAIL)
        public ServiceEnvironment environment;

        @JsonSetter(nulls = Nulls.FAIL)
        public ServiceType serviceType;

        @Size(max = 4000)
        public String description;

        @Size(max = 2048)
        public String baseUrl;

        private boolean descriptionPresent;
        private boolean baseUrlPresent;

        @JsonSetter("description")
        public void setDescription(String description) {
            this.description = description;
            descriptionPresent = true;
        }

        @JsonSetter("baseUrl")
        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            baseUrlPresent = true;
        }

        public boolean hasDescription() { return descriptionPresent; }
        public boolean hasBaseUrl() { return baseUrlPresent; }
    }

    public record ConfigurationInput(
            @Size(max = 2048) String endpointUrl, HealthCheckMethod method, Integer expectedStatusMin,
            Integer expectedStatusMax, Integer intervalSeconds, Integer timeoutMs,
            Integer failureThreshold, Integer recoveryThreshold) {}

    public record ServiceView(UUID id, UUID organizationId, String name, String slug, String description,
            ServiceEnvironment environment, ServiceType serviceType, String baseUrl, boolean active,
            UUID createdBy, Instant createdAt, Instant updatedAt) {
        public static ServiceView from(MonitoredService value) {
            return new ServiceView(value.getId(), value.getOrganizationId(), value.getName(), value.getSlug(),
                    value.getDescription(), value.getEnvironment(), value.getServiceType(), value.getBaseUrl(),
                    value.isActive(), value.getCreatedBy(), value.getCreatedAt(), value.getUpdatedAt());
        }
    }

    public record ConfigurationView(UUID id, UUID serviceId, String endpointUrl,
            HealthCheckMethod method, int expectedStatusMin, int expectedStatusMax, int intervalSeconds,
            int timeoutMs, int failureThreshold, int recoveryThreshold, boolean enabled, Instant nextCheckAt,
            Instant createdAt, Instant updatedAt) {
        public static ConfigurationView from(HealthCheckConfig config) {
            return new ConfigurationView(config.getId(), config.getServiceId(), config.getEndpointUrl(),
                    config.getMethod(), config.getExpectedStatusMin(), config.getExpectedStatusMax(),
                    config.getIntervalSeconds(), config.getTimeoutMs(), config.getFailureThreshold(),
                    config.getRecoveryThreshold(), config.isEnabled(), config.getNextCheckAt(),
                    config.getCreatedAt(), config.getUpdatedAt());
        }
    }

    public record HealthView(UUID serviceId, HealthStatus status, int consecutiveFailures, int consecutiveSuccesses,
            Instant lastCheckedAt, Instant lastSuccessAt, Instant lastFailureAt, Long lastResponseTimeMs,
            Instant statusChangedAt, Instant updatedAt) {
        public static HealthView from(ServiceHealthState state) {
            return new HealthView(state.getServiceId(), state.getStatus(), state.getConsecutiveFailures(),
                    state.getConsecutiveSuccesses(), state.getLastCheckedAt(), state.getLastSuccessAt(),
                    state.getLastFailureAt(), state.getLastResponseTimeMs(), state.getStatusChangedAt(), state.getUpdatedAt());
        }
    }

    public record ResultView(UUID id, UUID serviceId, UUID healthCheckConfigId, boolean success,
            Integer statusCode, Long responseTimeMs, HealthCheckErrorType errorType, Instant checkedAt,
            com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome.Kind outcomeKind,
            UUID executionId, Long configurationRevision) {
        public static ResultView from(HealthCheckResult result) {
            return new ResultView(result.getId(), result.getServiceId(), result.getHealthCheckConfigId(),
                    result.isSuccess(), result.getStatusCode(), result.getResponseTimeMs(), result.getErrorType(),
                    result.getCheckedAt(), result.getOutcomeKind(), result.getExecutionId(), result.getConfigurationRevision());
        }
    }

    public record PageView<T>(List<T> items, int page, int size, boolean hasNext) {
        public static <T> PageView<T> from(Slice<T> slice) {
            return new PageView<>(slice.getContent(), slice.getNumber(), slice.getSize(), slice.hasNext());
        }
    }
}
