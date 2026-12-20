package com.opspilot.monitoring.integration;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.opspilot.monitoring.alert.enums.AlertSeverity;
import com.opspilot.monitoring.alert.enums.AlertStatus;
import com.opspilot.monitoring.alert.processing.AlertProjection;
import com.opspilot.monitoring.exception.MonitoringProblems.Rejected;
import com.opspilot.monitoring.integration.WebhookContracts.*;
import com.opspilot.monitoring.support.MonitoringPostgresTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.*;

class WebhookTransactionTests extends MonitoringPostgresTest {
    @Autowired JdbcTemplate db;
    @Autowired IntegrationManagement management;
    @Autowired WebhookIngestion ingestion;
    @Autowired AlertProjection projection;
    @Autowired TransactionTemplate tx;
    UUID tenant,service,id;
    byte[] digest;

    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry registry) { useIsolatedSchema(registry,"webhook_transactions"); }

    @BeforeEach
    void fixture() {
        db.execute("truncate services cascade");
        tenant=UUID.randomUUID();
        service=UUID.randomUUID();
        db.update("insert into services(id,organization_id,name,slug,environment,service_type,created_by) values (?,?,'App','app','TEST','OTHER',?)",
                service,tenant,UUID.randomUUID());
        var issued=management.create(tenant,new Create(service,"Generic",Type.GENERIC_WEBHOOK));
        id=issued.integration().id();
        digest=WebhookDigests.credential(issued.token());
    }
    Event firing(String key) {
        return new Event(key,key,1,AlertStatus.FIRING,AlertSeverity.HIGH,"Threshold reached",null,Instant.EPOCH);
    }
    boolean step() { return projection.processOne(1000,60000); }
    int count(String table) { return db.queryForObject("select count(*) from "+table,Integer.class); }

    @Test
    void acceptanceAndProjectionRollBackIndependently() {
        var event=firing("pressure");
        db.execute("alter table health_transition_events add constraint reject_external_event check (integration_id is null)");
        try {
            assertThatThrownBy(()->ingestion.accept(id,digest,event)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(count("webhook_conditions")).isZero();
            assertThat(count("webhook_deliveries")).isZero();
        } finally { db.execute("alter table health_transition_events drop constraint reject_external_event"); }
        assertThat(ingestion.accept(id,digest,event).disposition()).isEqualTo("ACCEPTED");
        db.execute("alter table alert_occurrences add constraint reject_external_evidence check (integration_id is null)");
        try {
            assertThat(step()).isTrue();
            assertThat(count("alerts")).isZero();
            assertThat(db.queryForObject("select processed_at is null and attempts=1 from health_transition_events",Boolean.class)).isTrue();
        } finally { db.execute("alter table alert_occurrences drop constraint reject_external_evidence"); }
        db.update("update health_transition_events set retry_at=now()");
        assertThat(step()).isTrue();
        assertThat(ingestion.accept(id,digest,event).disposition()).isEqualTo("DUPLICATE");
        assertThat(count("alert_occurrences")).isOne();
    }

    @Test
    void retirementUsesBoundedCommitsWithoutAllowingLaterWorkToOvertake() {
        for(int i=0;i<26;i++) {
            ingestion.accept(id,digest,firing("condition-"+i));
            assertThat(step()).isTrue();
        }
        assertThat(projection.reconcileOne()).isFalse();
        management.disable(tenant,id);
        assertThat(step()).isTrue();
        assertThat(db.queryForObject("select count(*) from alerts where status='FIRING'",Integer.class)).isOne();
        assertThat(db.queryForObject("select processed_at is null from health_transition_events where event_type='INTEGRATION_DISABLED'",Boolean.class)).isTrue();
        assertThat(step()).isTrue();
        assertThat(count("alert_occurrences")).isEqualTo(52);
        assertThat(db.queryForObject("select count(*) from health_transition_events where processed_at is null",Integer.class)).isZero();
    }

    @Test
    void concurrentDuplicateSubmissionsWriteOnce() throws Exception {
        var event=firing("same");
        try(var workers=Executors.newFixedThreadPool(2)) {
            var ready=new CountDownLatch(1);
            var first=workers.submit(()->{ ready.await(5,TimeUnit.SECONDS); return ingestion.accept(id,digest,event); });
            var second=workers.submit(()->{ ready.countDown(); return ingestion.accept(id,digest,event); });
            var left=first.get(8,TimeUnit.SECONDS);
            var right=second.get(8,TimeUnit.SECONDS);
            assertThat(left.deliveryId()).isEqualTo(right.deliveryId());
            assertThat(java.util.List.of(left.disposition(),right.disposition())).containsExactlyInAnyOrder("ACCEPTED","DUPLICATE");
        }
        assertThat(count("health_transition_events")).isOne();
    }

    @Test
    void admissionDoesNotSurviveConcurrentRotationOrDisable() throws Exception {
        for(boolean rotate:new boolean[]{true,false}) {
            byte[] admitted=digest;
            management.admit(id,admitted);
            var changed=new CountDownLatch(1);
            var release=new CountDownLatch(1);
            try(var workers=Executors.newFixedThreadPool(2)) {
                var writer=workers.submit(()->tx.executeWithoutResult(status->{
                    if (rotate) digest=WebhookDigests.credential(management.rotate(tenant,id).token());
                    else management.disable(tenant,id);
                    changed.countDown();
                    try { assertThat(release.await(5,TimeUnit.SECONDS)).isTrue(); }
                    catch(InterruptedException interrupted){ throw new AssertionError(interrupted); }
                }));
                try {
                    assertThat(changed.await(5,TimeUnit.SECONDS)).isTrue();
                    var delivery=workers.submit(()->ingestion.accept(id,admitted,firing("racing")));
                    release.countDown();
                    writer.get(8,TimeUnit.SECONDS);
                    assertThatThrownBy(()->delivery.get(8,TimeUnit.SECONDS)).hasCauseInstanceOf(Rejected.class);
                } finally { release.countDown(); }
            }
        }
        assertThat(count("webhook_deliveries")).isZero();
    }
}
