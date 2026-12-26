package com.opspilot.monitoring.outbox;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import com.opspilot.monitoring.messaging.AlertLifecycleKafka;
import com.opspilot.monitoring.outbox.OutboxProcessing.Claim;
import com.opspilot.monitoring.outbox.OutboxProcessing.Failure;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.apache.kafka.common.errors.RetriableException;
import org.apache.kafka.common.errors.SerializationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.SmartLifecycle;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "monitoring.kafka.producer-enabled", havingValue = "true")
public class OutboxKafkaRelay implements SmartLifecycle {
    private static final Logger LOG = LoggerFactory.getLogger(OutboxKafkaRelay.class);
    private static final String METRIC = "monitoring.outbox.relay.";
    // OutboxProcessing gives completion five seconds. Allow additional time for
    // the lease recheck and handing the record to the producer.
    private static final long COMPLETION_MARGIN_MS = 6000;

    private final OutboxProcessing processing;
    private final KafkaTemplate<Object, Object> kafka;
    private final String topic;
    private final MeterRegistry metrics;
    private final Timer latency;
    private final long pollMs;
    private final int concurrency;
    private final long shutdownMs;
    private final long deliveryMs;
    private final long requiredMs;
    private final UUID owner = UUID.randomUUID();
    private final AtomicInteger active = new AtomicInteger();
    private volatile boolean running;
    private ScheduledThreadPoolExecutor workers;

    public OutboxKafkaRelay(OutboxProcessing processing, KafkaTemplate<Object, Object> kafka,
            AlertLifecycleKafka lifecycle, KafkaProperties producer, OutboxSettings outbox, MeterRegistry metrics,
            @Value("${monitoring.kafka.poll-ms:1000}") long pollMs,
            @Value("${monitoring.kafka.concurrency:4}") int concurrency,
            @Value("${monitoring.kafka.shutdown-ms:30000}") long shutdownMs) {
        var config = producer.buildProducerProperties();
        deliveryMs = positiveMillis(config, "delivery.timeout.ms");
        requiredMs = deliveryMs + positiveMillis(config, "max.block.ms") + COMPLETION_MARGIN_MS;
        if (pollMs < 10 || pollMs > 60000 || concurrency < 1 || concurrency > 100
                || requiredMs >= outbox.leaseSeconds() * 1000L
                || shutdownMs < requiredMs || shutdownMs > 120000
                || producer.getProducer().getTransactionIdPrefix() != null
                || !"all".equals(config.get("acks"))
                || !"true".equals(String.valueOf(config.get("enable.idempotence")))) {
            throw new IllegalArgumentException("Invalid Kafka relay settings or lease budget");
        }
        this.processing = processing;
        this.kafka = kafka;
        this.topic = lifecycle.topic();
        this.metrics = metrics;
        this.pollMs = pollMs;
        this.concurrency = Math.min(concurrency, outbox.batchSize());
        this.shutdownMs = shutdownMs;
        this.latency = metrics.timer(METRIC + "publication.latency");
        metrics.gauge(METRIC + "active", active);
    }

    private static long positiveMillis(Map<String, Object> config, String key) {
        try {
            int value = Integer.parseInt(String.valueOf(config.get(key)));
            if (value > 0) return value;
        } catch (NumberFormatException ignored) {
            // Avoid exposing configuration values in diagnostics.
        }
        throw new IllegalArgumentException("Invalid Kafka relay timeout " + key);
    }

    @Override
    public synchronized void start() {
        if (running) return;
        workers = new ScheduledThreadPoolExecutor(concurrency, task -> {
            Thread thread = new Thread(task, "alert-outbox-relay");
            thread.setDaemon(true);
            return thread;
        });
        running = true;
        for (int slot = 0; slot < concurrency; slot++) {
            workers.scheduleWithFixedDelay(this::cycle, 0, pollMs, TimeUnit.MILLISECONDS);
        }
    }

    @Override
    public synchronized void stop() {
        if (!running) return;
        running = false;
        workers.shutdown();
        try {
            if (!workers.awaitTermination(shutdownMs, TimeUnit.MILLISECONDS)) workers.shutdownNow();
        } catch (InterruptedException interrupted) {
            workers.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void cycle() {
        if (!running) return;
        metrics.counter(METRIC + "cycles").increment();
        try {
            // Each slot claims only when it can publish immediately.
            for (Claim claim : processing.claim(owner, 1)) {
                if (running && processing.hasPublicationTime(claim, requiredMs) && running) publish(claim);
            }
        } catch (RuntimeException failure) {
            metrics.counter(METRIC + "database.failures", "operation", "processing").increment();
            LOG.warn("Outbox relay database operation failed. Pending claims can expire.");
        }
    }

    private void publish(Claim claim) {
        AlertEvent event = claim.event();
        active.incrementAndGet();
        Timer.Sample sample = Timer.start(metrics);
        try {
            kafka.send(topic, AlertLifecycleKafka.partitionKey(event), event).get(deliveryMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return;
        } catch (ExecutionException | TimeoutException | RuntimeException failure) {
            Failure category = classify(failure);
            metrics.counter(METRIC + "publication.failures", "category", category.name()).increment();
            LOG.warn("Outbox publication event_id={} outcome=failed failure_category={}", event.eventId(), category);
            processing.fail(event.eventId(), claim.owner(), claim.fencingToken(), category);
            return;
        } finally {
            active.decrementAndGet();
            sample.stop(latency);
        }
        metrics.counter(METRIC + "acknowledged").increment();
        LOG.debug("Outbox publication event_id={} outcome=acknowledged", event.eventId());
        try {
            // A stale result is counted by OutboxProcessing. The row remains recoverable.
            processing.complete(event.eventId(), claim.owner(), claim.fencingToken());
        } catch (RuntimeException failure) {
            metrics.counter(METRIC + "database.failures", "operation", "complete").increment();
            LOG.warn("Outbox completion event_id={} outcome=database_failure", event.eventId());
        }
    }

    private static Failure classify(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SerializationException) return Failure.SERIALIZATION;
            if (cause instanceof TimeoutException || cause instanceof org.apache.kafka.common.errors.TimeoutException) {
                return Failure.TIMEOUT;
            }
            if (cause instanceof RetriableException) return Failure.UNAVAILABLE;
        }
        return Failure.UNKNOWN;
    }
}
