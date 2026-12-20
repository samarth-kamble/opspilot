package com.opspilot.monitoring;

import com.opspilot.monitoring.alert.processing.AlertProjection;
import com.opspilot.monitoring.integration.IntegrationManagement;
import com.opspilot.monitoring.integration.WebhookIngestion;
import com.opspilot.monitoring.integration.WebhookContracts.*;
import com.opspilot.monitoring.alert.enums.AlertSeverity;
import com.opspilot.monitoring.alert.enums.AlertStatus;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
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
    private static UUID externalDelivery;
    private static final UUID EXECUTION = UUID.randomUUID();

    @DynamicPropertySource
    static void restartDatabase(DynamicPropertyRegistry registry) {
        useIsolatedSchema(registry, "transition_restart");
    }

    @Test
    @Order(1)
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void commitOutageThenStopApplication(@Autowired JdbcTemplate jdbc, @Autowired ApplyHealthCheckObservation processor,
            @Autowired IntegrationManagement integrations,@Autowired WebhookIngestion ingress) throws Exception {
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
        var machine=integrations.create(tenant,new Create(service,"Restart test",Type.GENERIC_WEBHOOK));
        var digest=MessageDigest.getInstance("SHA-256").digest(machine.token().getBytes(StandardCharsets.US_ASCII));
        externalDelivery=ingress.accept(machine.integration().id(),digest,
                new Event("first","availability",1,AlertStatus.FIRING,AlertSeverity.HIGH,"External outage",null,Instant.EPOCH)).deliveryId();
    }

    @Test
    @Order(2)
    void restartedApplicationReadsPendingOutage(@Autowired HealthTransitionEventRepository events,
            @Autowired AlertProjection projection,@Autowired JdbcTemplate db) {
        assertThat(events.findByProcessedAtIsNullOrderByEventSequence(PageRequest.of(0, 1)))
                .singleElement().satisfies(event -> assertThat(event.getExecutionId()).isEqualTo(EXECUTION));
        assertThat(projection.processOne(1000,60000)).isTrue();
        assertThat(events.findByExecutionId(EXECUTION).orElseThrow().getProcessedAt()).isNotNull();
        assertThat(projection.processOne(1000,60000)).isTrue();
        assertThat(db.queryForObject("select processed_at is not null from health_transition_events where delivery_id=?",Boolean.class,externalDelivery)).isTrue();
        assertThat(db.queryForList("select distinct fingerprint from alerts",String.class)).hasSize(2);
        assertThat(projection.reconcileOne()).isFalse();
    }
}
