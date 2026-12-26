package com.opspilot.incident.operations;

import java.sql.SQLException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class IncidentOperationalMetricsTests {

    @Test
    void listenerAndLagStayCurrentWhileTheDatabaseSamplerIsBlocked() throws Exception {
        var source = mock(DataSource.class);
        var blocked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(source.getConnection()).thenAnswer(call -> {
            blocked.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("test deadline elapsed");
            throw new SQLException("fixture unavailable");
        });
        var listener = mock(MessageListenerContainer.class);
        var running = new AtomicBoolean(true);
        when(listener.isRunning()).thenAnswer(call -> running.get());
        var registry = mock(KafkaListenerEndpointRegistry.class);
        when(registry.getListenerContainer("incident-alert-inbox")).thenReturn(listener);
        var beans = new StaticListableBeanFactory();
        beans.addBean("listenerRegistry", registry);
        var metrics = new SimpleMeterRegistry();
        var config = new IncidentOperationalMetrics();
        var lag = new AtomicInteger(7);
        metrics.gauge("kafka.consumer.fetch.manager.records.lag.max", lag);
        config.incidentConsumerMetrics(beans.getBeanProvider(KafkaListenerEndpointRegistry.class), true).bindTo(metrics);
        try (var samples = config.incidentOperationalSamples(source, metrics, 30000);
             var executor = Executors.newSingleThreadExecutor()) {
            var sampling = executor.submit(samples::refresh);
            try {
                assertThat(blocked.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(metrics.get("incident.inbox.consumer.state").gauge().value()).isEqualTo(2);
                assertThat(metrics.get("incident.inbox.consumer.lag.max").gauge().value()).isEqualTo(7);
                running.set(false);
                lag.set(0);
                assertThat(metrics.get("incident.inbox.consumer.state").gauge().value()).isEqualTo(1);
                assertThat(metrics.get("incident.inbox.consumer.lag.max").gauge().value()).isZero();
                assertThat(metrics.get("incident.inbox.pending.age.seconds").gauge().value()).isNaN();
            } finally {
                release.countDown();
            }
            sampling.get(5, TimeUnit.SECONDS);
        } finally {
            metrics.close();
        }
    }
}
