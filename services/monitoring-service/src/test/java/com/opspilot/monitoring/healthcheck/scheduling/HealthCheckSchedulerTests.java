package com.opspilot.monitoring.healthcheck.scheduling;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.opspilot.monitoring.healthcheck.enums.HealthCheckMethod;
import com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome;
import com.opspilot.monitoring.healthcheck.execution.HttpHealthCheckExecutor;
import com.opspilot.monitoring.healthcheck.observation.ApplyHealthCheckObservation;
import com.opspilot.monitoring.healthcheck.observation.ObservationProcessingResult;
import com.opspilot.monitoring.healthcheck.scheduling.HealthCheckLeases.Claim;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import static com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome.Kind.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class HealthCheckSchedulerTests {
    private final HealthCheckLeases leases = mock(HealthCheckLeases.class);
    private final HttpHealthCheckExecutor http = mock(HttpHealthCheckExecutor.class);
    private final ApplyHealthCheckObservation observations = mock(ApplyHealthCheckObservation.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final HealthCheckScheduler scheduler = new HealthCheckScheduler(leases, http, observations, meters,
            1, 100, 30, 10, 1000);
    private final Instant now = Instant.parse("2026-12-16T00:00:00Z");
    private final Claim claim = new Claim(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, UUID.randomUUID(),
            UUID.randomUUID(), 1, now, now.minusSeconds(3), false,
            new HttpHealthCheckExecutor.Request("https://probe.example.test/check", HealthCheckMethod.GET, 200, 299, 1000));

    @Test
    void boundedCapacityReturnsAfterFailureAndPollingCanResume() throws Exception {
        var subscribed = new CountDownLatch(1);
        var outcome = Sinks.<HealthCheckOutcome>one();
        when(leases.claim(any(), eq(1))).thenReturn(List.of(claim), List.of());
        when(http.execute(claim.request())).thenReturn(outcome.asMono().doOnSubscribe(ignored -> subscribed.countDown()));
        when(observations.complete(eq(claim), argThat(result -> result.kind() == INTERNAL_FAILURE)))
                .thenReturn(accepted());
        scheduler.start();
        try {
            scheduler.poll();
            assertThat(subscribed.await(5, TimeUnit.SECONDS)).isTrue();
            scheduler.poll();
            verify(leases, times(1)).claim(any(), eq(1));
            assertThat(active()).isEqualTo(1);
            outcome.emitError(new IllegalStateException("fixture failure"), Sinks.EmitFailureHandler.FAIL_FAST);
            await().atMost(Duration.ofSeconds(5)).until(() -> active() == 0);
            scheduler.poll();
            verify(leases, times(2)).claim(any(), eq(1));
            assertThat(meters.counter("monitoring.scheduler.completed", "outcome", "INTERNAL_FAILURE").count())
                    .isEqualTo(1);
        } finally {
            scheduler.stop();
        }
    }

    @Test
    void gracefulShutdownStopsClaimingAndAllowsRunningWorkToFinish() throws Exception {
        var subscribed = new CountDownLatch(1);
        var outcome = Sinks.<HealthCheckOutcome>one();
        when(leases.claim(any(), eq(1))).thenReturn(List.of(claim));
        when(http.execute(claim.request())).thenReturn(outcome.asMono().doOnSubscribe(ignored -> subscribed.countDown()));
        when(observations.complete(eq(claim), any())).thenReturn(accepted());
        scheduler.start();
        try {
            scheduler.poll();
            assertThat(subscribed.await(5, TimeUnit.SECONDS)).isTrue();
            Thread stopping = Thread.startVirtualThread(scheduler::stop);
            try {
                await().atMost(Duration.ofSeconds(2)).until(() -> !scheduler.isRunning());
                scheduler.poll();
                verify(leases, times(1)).claim(any(), eq(1));
                outcome.emitValue(new HealthCheckOutcome(SUCCESS, 204, 7, null, null, now),
                        Sinks.EmitFailureHandler.FAIL_FAST);
            } finally {
                stopping.join(Duration.ofSeconds(6));
            }
            verify(observations).complete(eq(claim), any());
            assertThat(active()).isZero();
        } finally {
            scheduler.stop();
        }
    }

    @Test
    void forcedShutdownCancelsTheSubscriptionAndLeavesTheClaimForRecovery() throws Exception {
        var subscribed = new CountDownLatch(1);
        var cancelled = new CountDownLatch(1);
        when(leases.claim(any(), eq(1))).thenReturn(List.of(claim));
        when(http.execute(claim.request())).thenReturn(Mono.<HealthCheckOutcome>never()
                .doOnSubscribe(ignored -> subscribed.countDown()).doOnCancel(cancelled::countDown));
        scheduler.start();
        try {
            scheduler.poll();
            assertThat(subscribed.await(5, TimeUnit.SECONDS)).isTrue();
            Thread stopping = Thread.startVirtualThread(() -> {
                Thread.currentThread().interrupt();
                scheduler.stop();
            });
            stopping.join(Duration.ofSeconds(2));
            assertThat(cancelled.await(5, TimeUnit.SECONDS)).isTrue();
            await().atMost(Duration.ofSeconds(5)).until(() -> active() == 0);
            assertThat(scheduler.isRunning()).isFalse();
            verifyNoInteractions(observations);
        } finally {
            scheduler.stop();
        }
    }

    private double active() {
        return meters.get("monitoring.scheduler.active").gauge().value();
    }

    private ObservationProcessingResult accepted() {
        return new ObservationProcessingResult(claim.executionId(), now, true, null, null, null);
    }
}
