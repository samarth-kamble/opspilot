package com.opspilot.monitoring;

import com.opspilot.monitoring.alert.processing.AlertProjection;
import java.time.Instant;
import java.util.UUID;

import com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome;
import com.opspilot.monitoring.healthcheck.observation.ApplyHealthCheckObservation;
import com.opspilot.monitoring.healthcheck.observation.HealthCheckObservation;
import com.opspilot.monitoring.healthtransition.repository.HealthTransitionEventRepository;
import com.opspilot.monitoring.support.MonitoringPostgresTest;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PendingTransitionRestartTests extends MonitoringPostgresTest {
    private static final UUID EXECUTION = UUID.randomUUID();

    @DynamicPropertySource
    static void restartDatabase(DynamicPropertyRegistry registry) {
        useIsolatedSchema(registry, "transition_restart");
    }

    @Test
    @Order(1)
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void commitOutageThenStopApplication(@Autowired JdbcTemplate jdbc, @Autowired ApplyHealthCheckObservation processor) {
        var tenant = UUID.randomUUID();
        var service = UUID.randomUUID();
        var config = UUID.randomUUID();
        jdbc.update("""
                insert into services(id,organization_id,name,slug,environment,service_type,created_by)
                values (?,?,'Test','test','TEST','OTHER',?)
                """, service, tenant, UUID.randomUUID());
        jdbc.update("""
                insert into health_check_configs(id,organization_id,service_id,endpoint_url,failure_threshold)
                values (?,?,?,'https://probe.test',1)
                """, config, tenant, service);
        var failure = new HealthCheckOutcome(HealthCheckOutcome.Kind.TARGET_FAILURE, 500, 1,
                HealthCheckOutcome.ErrorCategory.HTTP_ERROR, null, Instant.now());
        assertThat(processor.apply(new HealthCheckObservation(EXECUTION, tenant, service, config, 1, failure))
                .transitioned()).isTrue();
    }

    @Test
    @Order(2)
    void restartedApplicationReadsPendingOutage(@Autowired HealthTransitionEventRepository events,
            @Autowired AlertProjection projection) {
        assertThat(events.findByProcessedAtIsNullOrderByEventSequence(PageRequest.of(0, 1)))
                .singleElement().satisfies(event -> assertThat(event.getExecutionId()).isEqualTo(EXECUTION));
        assertThat(projection.processOne(1000,60000)).isTrue();
        assertThat(events.findByExecutionId(EXECUTION).orElseThrow().getProcessedAt()).isNotNull();
    }
}
