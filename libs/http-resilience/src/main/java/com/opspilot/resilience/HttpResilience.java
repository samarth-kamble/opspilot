package com.opspilot.resilience;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.ResourceAccessException;

/** Process-local admission and circuit state for fixed upstream operations. */
public final class HttpResilience {
    public enum Operation {
        IDENTITY_JWKS(true), IDENTITY_SESSION(true), IDENTITY_ASSIGNEE(true),
        IDENTITY_ROUTE(false), MONITORING_ROUTE(false), INCIDENT_ROUTE(false), MONITORING_ALERT(false);

        final boolean security;

        Operation(boolean security) {
            this.security = security;
        }
    }

    private final CircuitBreakerConfig configuration;
    private final int securityCapacity;
    private final int operationCapacity;
    private final MeterRegistry metrics;
    private final Map<Operation, Boundary> boundaries = new ConcurrentHashMap<>();

    public HttpResilience(Environment environment, MeterRegistry metrics) {
        this.metrics = metrics;
        int window = setting(environment, "window", 20, 2, 1000);
        configuration = CircuitBreakerConfig.custom()
                .slidingWindowSize(window)
                .minimumNumberOfCalls(setting(environment, "min-calls", 10, 1, window))
                .failureRateThreshold(setting(environment, "failure-percent", 50, 1, 100))
                .waitDurationInOpenState(Duration.ofMillis(setting(environment, "open-ms", 30000, 100, 600000)))
                .permittedNumberOfCallsInHalfOpenState(setting(environment, "half-open-calls", 3, 1, 100))
                .build();
        securityCapacity = setting(environment, "security-capacity", 32, 1, 1024);
        operationCapacity = setting(environment, "operation-capacity", 48, 1, 1024);
    }

    private static int setting(Environment config, String name, int fallback, int min, int max) {
        int value = config.getProperty("opspilot.http-resilience." + name, Integer.class, fallback);
        if (value < min || value > max) throw new IllegalArgumentException("Invalid HTTP resilience setting " + name);
        return value;
    }

    public Boundary boundary(Operation operation) {
        return boundaries.computeIfAbsent(operation, key ->
                new Boundary(key.name().toLowerCase(java.util.Locale.ROOT), key.security ? securityCapacity : operationCapacity));
    }

    public static boolean isTimeout(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof TimeoutException || cause instanceof HttpTimeoutException
                    || cause instanceof SocketTimeoutException
                    || cause.getClass().getSimpleName().endsWith("TimeoutException")) return true;
        }
        return false;
    }

    public final class Boundary {
        private final CircuitBreaker breaker;
        private final Semaphore slots;
        private final String name;
        private final Timer duration;

        private Boundary(String name, int capacity) {
            this.name = name;
            this.breaker = CircuitBreaker.of(name, configuration);
            this.slots = new Semaphore(capacity);
            this.duration = metrics.timer("opspilot.http.dependency.duration", "operation", name);
            metrics.gauge("opspilot.http.dependency.state", java.util.List.of(io.micrometer.core.instrument.Tag.of("operation", name)),
                    breaker, candidate -> switch (candidate.getState()) {
                        case CLOSED, METRICS_ONLY, DISABLED -> 0;
                        case OPEN, FORCED_OPEN -> 1;
                        case HALF_OPEN -> 2;
                    });
            breaker.getEventPublisher().onStateTransition(event -> metrics.counter("opspilot.http.dependency.transitions",
                    "operation", name, "transition", event.getStateTransition().name()).increment());
        }

        /** Admission never waits. An uncompleted permit is neutral on close. */
        public Permit acquire() {
            if (!slots.tryAcquire()) {
                count("bulkhead");
                throw new ResourceAccessException("Dependency capacity is unavailable.");
            }
            if (!breaker.tryAcquirePermission()) {
                slots.release();
                count("circuit_open");
                throw new ResourceAccessException("Dependency circuit is open.");
            }
            return new Permit();
        }

        private void count(String outcome) {
            metrics.counter("opspilot.http.dependency.outcomes", "operation", name, "outcome", outcome).increment();
        }

        public final class Permit implements AutoCloseable {
            private final long start = System.nanoTime();
            private boolean completed;
            private boolean closed;

            public synchronized void status(int status) {
                complete(status >= 500 && status <= 599, status == 504);
            }

            public synchronized void failure(Throwable failure) {
                complete(true, isTimeout(failure));
            }

            private void complete(boolean failed, boolean timeout) {
                if (completed || closed) return;
                completed = true;
                long elapsed = System.nanoTime() - start;
                if (failed) {
                    count(timeout ? "timeout" : "failure");
                    breaker.onError(elapsed, TimeUnit.NANOSECONDS, new IOException("Dependency request failed."));
                } else {
                    count("success");
                    breaker.onSuccess(elapsed, TimeUnit.NANOSECONDS);
                }
            }

            @Override
            public synchronized void close() {
                if (closed) return;
                closed = true;
                try {
                    if (!completed) breaker.releasePermission();
                    duration.record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
                } finally {
                    slots.release();
                }
            }
        }

        /** Keep capacity through body consumption and close, including streaming read failures. */
        public ClientHttpRequestInterceptor interceptor() {
            return (request, body, execution) -> {
                var correlation = org.slf4j.MDC.get(CorrelationIds.LOG_KEY);
                if (correlation != null) request.getHeaders().set(CorrelationIds.HEADER, correlation);
                var permit = acquire();
                try {
                    var response = execution.execute(request, body);
                    return new ClientHttpResponse() {
                        @Override public HttpStatusCode getStatusCode() throws IOException {
                            try {
                                return response.getStatusCode();
                            } catch (IOException failure) {
                                permit.failure(failure);
                                throw failure;
                            }
                        }
                        @Override public String getStatusText() throws IOException { return response.getStatusText(); }
                        @Override public HttpHeaders getHeaders() { return response.getHeaders(); }
                        @Override public InputStream getBody() throws IOException {
                            try {
                                return new FilterInputStream(response.getBody()) {
                                    @Override public int read() throws IOException {
                                        try { return super.read(); }
                                        catch (IOException failure) { permit.failure(failure); throw failure; }
                                    }
                                    @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                                        try { return super.read(bytes, offset, length); }
                                        catch (IOException failure) { permit.failure(failure); throw failure; }
                                    }
                                };
                            } catch (IOException failure) {
                                permit.failure(failure);
                                throw failure;
                            }
                        }
                        @Override public void close() {
                            try {
                                int status = getStatusCode().value();
                                response.close();
                                permit.status(status);
                            } catch (IOException failure) {
                                response.close();
                            } finally {
                                permit.close();
                            }
                        }
                    };
                } catch (IOException | RuntimeException failure) {
                    permit.failure(failure);
                    permit.close();
                    throw failure;
                }
            };
        }
    }
}
