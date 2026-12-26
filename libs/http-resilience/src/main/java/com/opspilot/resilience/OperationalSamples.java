package com.opspilot.resilience;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.DoubleSupplier;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

/** Samples fixed measurements on a dedicated thread. Scrapes read snapshots only. */
public final class OperationalSamples implements AutoCloseable {
    private final MeterRegistry registry;
    private final long intervalMs;
    private final ScheduledExecutorService executor;
    private final List<Sample> samples = new ArrayList<>();

    public OperationalSamples(MeterRegistry registry, long intervalMs) {
        if (intervalMs < 5000 || intervalMs > 300000) throw new IllegalArgumentException("Invalid sample interval");
        this.registry = registry;
        this.intervalMs = intervalMs;
        executor = Executors.newSingleThreadScheduledExecutor(task -> {
            var thread = new Thread(task, "operational-samples");
            thread.setDaemon(true);
            return thread;
        });
    }

    public OperationalSamples add(String name, DoubleSupplier read) {
        var sample = new Sample(read);
        samples.add(sample);
        Gauge.builder(name, sample, value -> value.value).register(registry);
        return this;
    }

    public void start() {
        executor.scheduleWithFixedDelay(this::refresh, 0, intervalMs, TimeUnit.MILLISECONDS);
    }

    public synchronized void refresh() {
        for (Sample sample : samples) {
            try {
                sample.value = sample.read.getAsDouble();
            } catch (RuntimeException unavailable) {
                sample.value = Double.NaN;
            }
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }

    private static final class Sample {
        final DoubleSupplier read;
        volatile double value = Double.NaN;

        Sample(DoubleSupplier read) {
            this.read = read;
        }
    }
}
