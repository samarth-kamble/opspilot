package com.opspilot.monitoring.operations;

import javax.sql.DataSource;

import com.opspilot.resilience.OperationalSamples;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration(proxyBeanMethods = false)
class MonitoringOperationalMetrics {
    @Bean(initMethod = "start", destroyMethod = "close")
    @DependsOnDatabaseInitialization
    OperationalSamples monitoringOperationalSamples(DataSource source, MeterRegistry metrics,
            @Value("${opspilot.operations.sample-ms:30000}") long interval) {
        var db = new JdbcTemplate(source);
        db.setQueryTimeout(2);
        return new OperationalSamples(metrics, interval)
                .add("monitoring.scheduler.due.delay.seconds", () -> age(db, """
                        SELECT GREATEST(next_check_at, COALESCE(lease_expires_at, next_check_at)) AS due_at
                        FROM health_check_configs WHERE is_enabled AND next_check_at IS NOT NULL
                            AND GREATEST(next_check_at, COALESCE(lease_expires_at, next_check_at)) <= statement_timestamp()
                        ORDER BY due_at, id LIMIT 1
                        """))
                .add("monitoring.alert.pending.age.seconds", () -> age(db, """
                        SELECT created_at FROM health_transition_events WHERE processed_at IS NULL
                        ORDER BY created_at LIMIT 1
                        """))
                .add("monitoring.outbox.pending.age.seconds", () -> age(db, """
                        SELECT created_at FROM alert_outbox WHERE publication_status='PENDING'
                        ORDER BY created_at LIMIT 1
                        """))
                .add("monitoring.outbox.claims.expired", () -> count(db, """
                        SELECT 1 FROM alert_outbox WHERE publication_status='PENDING'
                            AND lease_expires_at <= statement_timestamp()
                        ORDER BY lease_expires_at LIMIT 1000
                        """))
                .add("monitoring.outbox.retry.backlog", () -> count(db, """
                        SELECT 1 FROM alert_outbox WHERE publication_status='PENDING' AND failure_category IS NOT NULL
                        ORDER BY next_attempt_at LIMIT 1000
                        """));
    }

    private static double age(JdbcTemplate db, String oldest) {
        return db.queryForObject("SELECT greatest(0,extract(epoch FROM (statement_timestamp() - (" + oldest
                + "))))::double precision", Double.class);
    }

    private static long count(JdbcTemplate db, String candidates) {
        return db.queryForObject("SELECT count(*) FROM (" + candidates + ") bounded", Long.class);
    }
}
