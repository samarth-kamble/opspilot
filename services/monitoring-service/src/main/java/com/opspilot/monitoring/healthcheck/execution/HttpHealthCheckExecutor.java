package com.opspilot.monitoring.healthcheck.execution;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.SSLException;

import com.opspilot.monitoring.healthcheck.entity.HealthCheckConfig;
import com.opspilot.monitoring.healthcheck.enums.HealthCheckMethod;
import io.netty.channel.ChannelOption;
import io.netty.channel.ConnectTimeoutException;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.ssl.SslHandshakeTimeoutException;
import io.netty.handler.timeout.ReadTimeoutException;
import io.netty.resolver.NoopAddressResolverGroup;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.Disposable;
import reactor.core.Disposables;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.client.PrematureCloseException;

import static com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome.ErrorCategory.*;
import static com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome.Kind.*;

@Component
public final class HttpHealthCheckExecutor implements AutoCloseable {
    public static final int MAX_IN_FLIGHT = 16;
    private final OutboundDestinationPolicy policy;
    private final DnsLookup dns;
    private final Semaphore slots;
    private final Scheduler dnsScheduler;
    private final HttpClient client = HttpClient.newConnection()
            .resolver(NoopAddressResolverGroup.INSTANCE)
            .noProxy()
            .keepAlive(false)
            .disableRetry(true)
            .followRedirect(false)
            .httpResponseDecoder(decoder -> decoder.maxInitialLineLength(2048).maxHeaderSize(8192).maxChunkSize(4096));

    @Autowired
    public HttpHealthCheckExecutor(OutboundDestinationPolicy policy) {
        this(policy, host -> List.of(InetAddress.getAllByName(host)), MAX_IN_FLIGHT);
    }

    HttpHealthCheckExecutor(OutboundDestinationPolicy policy, DnsLookup dns, int maxInFlight) {
        this.policy = policy;
        this.dns = dns;
        slots = new Semaphore(maxInFlight);
        dnsScheduler = Schedulers.fromExecutorService(new ThreadPoolExecutor(4, 4, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(MAX_IN_FLIGHT),
                Thread.ofPlatform().daemon().name("monitoring-dns-", 0).factory()));
    }

    public record Request(String endpointUrl, HealthCheckMethod method, int expectedStatusMin, int expectedStatusMax,
            int timeoutMs) {
        public static Request from(HealthCheckConfig configuration) {
            return new Request(configuration.getEndpointUrl(), configuration.getMethod(),
                    configuration.getExpectedStatusMin(), configuration.getExpectedStatusMax(),
                    configuration.getTimeoutMs());
        }

        private boolean valid() {
            return method != null && expectedStatusMin >= 100 && expectedStatusMax <= 599
                    && expectedStatusMin <= expectedStatusMax && timeoutMs >= 100 && timeoutMs <= 30000;
        }
    }

    @FunctionalInterface
    interface DnsLookup {
        List<InetAddress> resolve(String host) throws UnknownHostException;
    }

    /** A cold, cancellable observation. Subscribing starts exactly one check. */
    public Mono<HealthCheckOutcome> execute(Request request) {
        return Mono.defer(() -> {
            var observation = new Observation(Instant.now(), System.nanoTime());
            if (request == null || !request.valid()) {
                return Mono.just(observation.outcome(INTERNAL_FAILURE, null, INVALID_CONFIGURATION,
                        "Health check configuration is invalid."));
            }

            final OutboundEndpoint endpoint;
            try {
                endpoint = OutboundEndpoint.parse(request.endpointUrl());
            } catch (IllegalArgumentException invalid) {
                return Mono.just(observation.outcome(SECURITY_REJECTED, null, SECURITY_BLOCKED,
                        "Health check destination is blocked."));
            }
            if (!slots.tryAcquire()) {
                return Mono.just(observation.outcome(INTERNAL_FAILURE, null, CAPACITY_EXCEEDED,
                        "Health check capacity is exhausted."));
            }

            var connecting = new AtomicBoolean();
            return Mono.using(Disposables::swap,
                    connection -> Mono.fromCallable(() -> policy.approve(endpoint, dns.resolve(endpoint.host())))
                            .subscribeOn(dnsScheduler)
                            .flatMap(address -> {
                                connecting.set(true);
                                return requestStatus(request, endpoint, address, connection);
                            })
                            .timeout(Duration.ofMillis(request.timeoutMs()))
                            .map(status -> statusOutcome(request, observation, status))
                            .onErrorResume(error -> Mono.just(failure(observation, error, connecting.get()))),
                    connection -> {
                        connection.dispose();
                        slots.release();
                    }, true);
        });
    }

    private Mono<Integer> requestStatus(Request request, OutboundEndpoint endpoint, InetSocketAddress approved,
            Disposable.Swap connection) {
        var transport = client.remoteAddress(() -> approved)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, Math.min(request.timeoutMs(), 3000))
                .responseTimeout(Duration.ofMillis(request.timeoutMs()))
                .doOnRequest((ignored, channel) -> connection.update(channel));
        // Reactor Netty's default secure() enables hostname checks using the name on
        // the pinned socket address.
        if (endpoint.secure())
            transport = transport.secure();

        return WebClient.builder().clientConnector(new ReactorClientHttpConnector(transport)).build()
                .method(HttpMethod.valueOf(request.method().name()))
                .uri(endpoint.requestTarget())
                .header(HttpHeaders.HOST, endpoint.authority())
                .exchangeToMono(response -> {
                    int status = response.statusCode().value();
                    // Status is the observation. Closing the single-use channel prevents draining a
                    // remote body.
                    connection.dispose();
                    return Mono.just(status);
                });
    }

    private HealthCheckOutcome statusOutcome(Request request, Observation observation, int status) {
        if (status < 100 || status > 599) {
            return observation.outcome(TARGET_FAILURE, null, HTTP_ERROR, "Health check returned an invalid HTTP status.");
        }
        if (status >= 300 && status < 400) {
            return observation.outcome(TARGET_FAILURE, status, HTTP_ERROR, "Health check returned a redirect status.");
        }
        if (status < request.expectedStatusMin() || status > request.expectedStatusMax()) {
            return observation.outcome(TARGET_FAILURE, status, HTTP_ERROR,
                    "Health check returned an unexpected HTTP status.");
        }
        return observation.outcome(SUCCESS, status, null, null);
    }

    private HealthCheckOutcome failure(Observation observation, Throwable failure, boolean connecting) {
        if (causedBy(failure, OutboundDestinationPolicy.Blocked.class)) {
            return observation.outcome(SECURITY_REJECTED, null, SECURITY_BLOCKED,
                    "Health check destination is blocked.");
        }
        if (causedBy(failure, RejectedExecutionException.class)) {
            return observation.outcome(INTERNAL_FAILURE, null, CAPACITY_EXCEEDED,
                    "Health check capacity is exhausted.");
        }
        if (causedBy(failure, TimeoutException.class) || causedBy(failure, SocketTimeoutException.class)
                || causedBy(failure, ConnectTimeoutException.class) || causedBy(failure, ReadTimeoutException.class)
                || causedBy(failure, SslHandshakeTimeoutException.class)) {
            return observation.outcome(connecting ? TARGET_FAILURE : INTERNAL_FAILURE, null, TIMEOUT,
                    "Health check deadline exceeded.");
        }
        if (causedBy(failure, UnknownHostException.class)) {
            return observation.outcome(TARGET_FAILURE, null, DNS_FAILURE,
                    "Health check hostname could not be resolved.");
        }
        if (causedBy(failure, SSLException.class)) {
            return observation.outcome(TARGET_FAILURE, null, TLS_ERROR, "Health check TLS validation failed.");
        }
        if (causedBy(failure, DecoderException.class)) {
            return observation.outcome(TARGET_FAILURE, null, HTTP_ERROR, "Health check response could not be read.");
        }
        if (connecting && (causedBy(failure, ConnectException.class) || causedBy(failure, IOException.class)
                || causedBy(failure, PrematureCloseException.class))) {
            return observation.outcome(TARGET_FAILURE, null, CONNECTION_FAILURE, "Health check connection failed.");
        }
        return observation.outcome(INTERNAL_FAILURE, null, INTERNAL_ERROR, "Health check could not be executed.");
    }

    private static boolean causedBy(Throwable failure, Class<? extends Throwable> type) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause))
                return true;
        }
        return false;
    }

    @Override
    @PreDestroy
    public void close() {
        dnsScheduler.dispose();
    }

    private record Observation(Instant time, long started) {
        HealthCheckOutcome outcome(HealthCheckOutcome.Kind kind, Integer status, HealthCheckOutcome.ErrorCategory error,
                String message) {
            return new HealthCheckOutcome(kind, status, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started),
                    error, message, time);
        }
    }
}
