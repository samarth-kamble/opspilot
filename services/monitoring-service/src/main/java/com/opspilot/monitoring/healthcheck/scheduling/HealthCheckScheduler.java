package com.opspilot.monitoring.healthcheck.scheduling;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome;
import com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome.Kind;
import com.opspilot.monitoring.healthcheck.execution.HttpHealthCheckExecutor;
import com.opspilot.monitoring.healthcheck.observation.ApplyHealthCheckObservation;
import com.opspilot.monitoring.healthcheck.scheduling.HealthCheckLeases.Claim;
import com.opspilot.monitoring.healthcheck.scheduling.HealthCheckLeases.LeaseExpiredException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import static com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome.ErrorCategory.INTERNAL_ERROR;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "monitoring.scheduler.enabled", havingValue = "true")
public class HealthCheckScheduler implements SmartLifecycle {
    private static final Logger LOG = LoggerFactory.getLogger(HealthCheckScheduler.class);
    private static final String METRIC = "monitoring.scheduler.";
    private final UUID owner = UUID.randomUUID();
    private final HealthCheckLeases leases;
    private final HttpHealthCheckExecutor executor;
    private final ApplyHealthCheckObservation observations;
    private final int concurrency;
    private final Duration retention;
    private final int retentionBatch;
    private final ThreadPoolExecutor workers;
    private final AtomicInteger active = new AtomicInteger();
    private final Counter claimed;
    private final Counter reclaimed;
    private final Counter rejected;
    private final EnumMap<Kind, Counter> completed = new EnumMap<>(Kind.class);
    private final Timer delay;
    private volatile boolean running;

    public HealthCheckScheduler(HealthCheckLeases leases, HttpHealthCheckExecutor executor,
            ApplyHealthCheckObservation observations, MeterRegistry meters,
            @Value("${monitoring.scheduler.concurrency:4}") int concurrency,
            @Value("${monitoring.scheduler.poll-interval-ms:1000}") long pollInterval,
            @Value("${monitoring.scheduler.retention-days:30}") int retentionDays,
            @Value("${monitoring.scheduler.retention-batch-size:500}") int retentionBatch,
            @Value("${monitoring.scheduler.cleanup-interval-ms:60000}") long cleanupInterval) {
        if (concurrency < 1 || concurrency > HttpHealthCheckExecutor.MAX_IN_FLIGHT
                || pollInterval < 100 || pollInterval > 60000 || retentionDays < 1 || retentionDays > 365
                || retentionBatch < 1 || retentionBatch > 1000 || cleanupInterval < 1000 || cleanupInterval > 86400000) {
            throw new IllegalArgumentException("Invalid monitoring scheduler settings");
        }
        this.leases = leases;
        this.executor = executor;
        this.observations = observations;
        this.concurrency = concurrency;
        retention = Duration.ofDays(retentionDays);
        this.retentionBatch = retentionBatch;
        workers = new ThreadPoolExecutor(concurrency, concurrency, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(concurrency), Thread.ofPlatform().daemon().name("monitoring-worker-", 0).factory());
        claimed = meters.counter(METRIC + "claimed");
        reclaimed = meters.counter(METRIC + "reclaimed");
        rejected = meters.counter(METRIC + "rejected");
        for (Kind kind : Kind.values()) {
            completed.put(kind, meters.counter(METRIC + "completed", "outcome", kind.name()));
        }
        delay = meters.timer(METRIC + "delay");
        meters.gauge(METRIC + "active", active);
    }

    @Scheduled(fixedDelayString = "${monitoring.scheduler.poll-interval-ms:1000}")
    public synchronized void poll() {
        int available = concurrency - active.get();
        if (!running || available <= 0) return;
        try {
            for (Claim claim : leases.claim(owner, available)) {
                claimed.increment();
                if (claim.reclaimed()) reclaimed.increment();
                delay.record(Duration.between(claim.dueAt(), claim.claimedAt()));
                if (!running) continue;
                active.incrementAndGet();
                try {
                    workers.execute(() -> run(claim));
                } catch (RejectedExecutionException shutdown) {
                    active.decrementAndGet();
                }
            }
        } catch (RuntimeException failure) {
            LOG.warn("Health check claim transaction failed");
        }
    }

    private void run(Claim claim) {
        try {
            HealthCheckOutcome outcome;
            try {
                outcome = executor.execute(claim.request()).block(Duration.ofSeconds(31));
            } catch (RuntimeException failure) {
                if (Thread.currentThread().isInterrupted()) return;
                outcome = null;
            }
            if (Thread.currentThread().isInterrupted()) return;
            if (outcome == null) {
                outcome = new HealthCheckOutcome(Kind.INTERNAL_FAILURE, null, 0, INTERNAL_ERROR, null, Instant.now());
            }
            if (observations.complete(claim, outcome).accepted()) {
                completed.get(outcome.kind()).increment();
            } else {
                rejected.increment();
            }
        } catch (LeaseExpiredException expired) {
            rejected.increment();
        } catch (RuntimeException failure) {
            LOG.warn("Health check completion transaction failed");
        } finally {
            active.decrementAndGet();
        }
    }

    @Scheduled(fixedDelayString = "${monitoring.scheduler.cleanup-interval-ms:60000}",
            initialDelayString = "${monitoring.scheduler.cleanup-interval-ms:60000}")
    public void cleanup() {
        if (!running) return;
        try {
            leases.prune(retention, retentionBatch);
        } catch (RuntimeException failure) {
            LOG.warn("Health check history cleanup transaction failed");
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public void start() {
        running = !workers.isShutdown();
    }

    @Override
    public void stop() {
        running = false;
        workers.shutdown();
        try {
            if (workers.awaitTermination(5, TimeUnit.SECONDS)) return;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        // Interrupting block() cancels the HTTP subscription. Unfinished leases expire normally.
        active.addAndGet(-workers.shutdownNow().size());
    }
}
