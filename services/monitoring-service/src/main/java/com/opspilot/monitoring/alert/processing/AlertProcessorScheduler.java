package com.opspilot.monitoring.alert.processing;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name="monitoring.alert.processor-enabled", havingValue="true")
public class AlertProcessorScheduler {
    private static final Logger LOG = LoggerFactory.getLogger(AlertProcessorScheduler.class);
    private final AlertProjection projection;
    private final MeterRegistry metrics;
    private final int batch, initial, maximum, reconcileBatch;
    private final boolean reconciliation;
    private final AtomicBoolean running = new AtomicBoolean();
    private long unavailableUntil;
    private int backoff;

    public AlertProcessorScheduler(AlertProjection projection, MeterRegistry metrics,
            @Value("${monitoring.alert.batch}") int batch, @Value("${monitoring.alert.retry-initial}") int initial,
            @Value("${monitoring.alert.retry-max}") int maximum, @Value("${monitoring.alert.poll-ms}") long poll,
            @Value("${monitoring.alert.reconcile-enabled}") boolean reconciliation,
            @Value("${monitoring.alert.reconcile-ms}") long reconcileInterval,
            @Value("${monitoring.alert.reconcile-batch}") int reconcileBatch) {
        if (batch < 1 || batch > 500 || reconcileBatch < 1 || reconcileBatch > 500 || initial < 100
                || maximum < initial || maximum > 600000 || poll < 100 || poll > 60000
                || reconcileInterval < 1000 || reconcileInterval > 86400000) {
            throw new IllegalArgumentException("Invalid alert processing limits");
        }
        this.projection = projection;
        this.metrics = metrics;
        this.batch = batch;
        this.initial = initial;
        this.maximum = maximum;
        this.reconciliation = reconciliation;
        this.reconcileBatch = reconcileBatch;
        LOG.info("Alert processing enabled: batch={}, reconciliation={}",batch,reconciliation);
    }

    @Scheduled(fixedDelayString="${monitoring.alert.poll-ms}")
    public void poll() { run(false); }

    @Scheduled(fixedDelayString="${monitoring.alert.reconcile-ms}")
    public void reconcile() { if (reconciliation) run(true); }

    private void run(boolean reconcile) {
        if (!running.compareAndSet(false,true)) return;
        long start = System.nanoTime();
        try {
            if (backoff > 0 && start - unavailableUntil < 0) return;
            int limit = reconcile ? reconcileBatch : batch;
            for (int i=0; i<limit && System.nanoTime()-start < TimeUnit.SECONDS.toNanos(2); i++) {
                if (!(reconcile ? projection.reconcileOne() : projection.processOne(initial,maximum))) break;
            }
            metrics.timer("monitoring.alert.cycle.duration","mode",reconcile ? "reconcile" : "process")
                    .record(System.nanoTime()-start,TimeUnit.NANOSECONDS);
            backoff = 0;
        } catch (RuntimeException failure) {
            backoff = backoff == 0 ? initial : Math.min(maximum,backoff*2);
            unavailableUntil = System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(backoff);
            metrics.counter("monitoring.alert.poll.failures").increment();
            LOG.warn("Alert processing unavailable; next attempt in at least {} ms",backoff);
        } finally {
            running.set(false);
        }
    }
}
