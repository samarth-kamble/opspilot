package com.opspilot.incident.operations;

import javax.sql.DataSource;

import com.opspilot.resilience.OperationalSamples;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;

@Configuration(proxyBeanMethods = false)
class IncidentOperationalMetrics {
    @Bean(initMethod = "start", destroyMethod = "close")
    @DependsOnDatabaseInitialization
    OperationalSamples incidentOperationalSamples(DataSource source, MeterRegistry metrics,
            ObjectProvider<KafkaListenerEndpointRegistry> registry,
            @Value("${incident.kafka.consumer-enabled:false}") boolean enabled,
            @Value("${opspilot.operations.sample-ms:30000}") long interval) {
        var db = new JdbcTemplate(source);
        db.setQueryTimeout(2);
        return new OperationalSamples(metrics, interval)
                .add("incident.inbox.pending.age.seconds", () -> db.queryForObject("""
                        SELECT greatest(0, extract(epoch FROM (statement_timestamp() - (
                            SELECT received_at FROM alert_event_inbox WHERE processing_status='PENDING'
                            ORDER BY received_at LIMIT 1))))::double precision
                        """, Double.class))
                .add("incident.inbox.processing.retry.backlog", () -> count(db, """
                        SELECT 1 FROM alert_event_inbox WHERE processing_status='PENDING' AND failure_category IS NOT NULL
                        ORDER BY next_attempt_at LIMIT 1000
                        """))
                .add("incident.inbox.quarantine.backlog", () -> count(db, """
                        SELECT 1 FROM alert_event_inbox WHERE processing_status='QUARANTINED'
                        ORDER BY quarantined_at LIMIT 1000
                        """))
                .add("incident.inbox.consumer.state", () -> {
                    if (!enabled) return 0;
                    var endpoints = registry.getIfAvailable();
                    var listener = endpoints == null ? null : endpoints.getListenerContainer("incident-alert-inbox");
                    return listener != null && listener.isRunning() ? 2 : 1;
                })
                .add("incident.inbox.consumer.lag.max", () -> metrics.find("kafka.consumer.fetch.manager.records.lag.max")
                        .gauges().stream()
                        .filter(gauge -> gauge.getId().getTag("topic") == null && gauge.getId().getTag("partition") == null)
                        .mapToDouble(gauge -> gauge.value()).filter(value -> Double.isFinite(value) && value >= 0)
                        .max().orElse(Double.NaN));
    }

    private static long count(JdbcTemplate db, String candidates) {
        return db.queryForObject("SELECT count(*) FROM (" + candidates + ") bounded", Long.class);
    }
}
