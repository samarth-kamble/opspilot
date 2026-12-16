package com.opspilot.monitoring.healthstate.domain;

import java.time.Instant;

import com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome;
import com.opspilot.monitoring.healthstate.domain.HealthStateMachine.State;
import org.junit.jupiter.api.Test;

import static com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome.ErrorCategory.*;
import static com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome.Kind.*;
import static com.opspilot.monitoring.healthstate.domain.HealthStateMachine.apply;
import static com.opspilot.monitoring.healthstate.enums.HealthStatus.*;
import static org.assertj.core.api.Assertions.assertThat;

class HealthStateMachineTests {
    private static final Instant START = Instant.parse("2026-12-16T10:00:00Z");
    private static final State INITIAL = new State(UNKNOWN, 0, 0, null, null, null, null, START);

    @Test
    void initialSuccessAndFailureRecordTargetTimestamps() {
        assertThat(apply(INITIAL, success(1), 3, 2))
                .isEqualTo(new State(HEALTHY, 0, 1, at(1), at(1), null, 7L, at(1)));
        assertThat(apply(INITIAL, failure(2), 3, 2))
                .isEqualTo(new State(DEGRADED, 1, 0, at(2), null, at(2), 11L, at(2)));
    }

    @Test
    void thresholdsCountConsecutiveTargetObservationsAndUpdateStatusTimeOnlyOnTransition() {
        var degraded = apply(INITIAL, failure(1), 3, 2);
        var stillDegraded = apply(degraded, failure(2), 3, 2);
        assertThat(stillDegraded).isEqualTo(new State(DEGRADED, 2, 0, at(2), null, at(2), 11L, at(1)));

        var healthy = apply(stillDegraded, success(3), 3, 2);
        assertThat(healthy).isEqualTo(new State(HEALTHY, 0, 1, at(3), at(3), at(2), 7L, at(3)));
        assertThat(apply(healthy, success(4), 3, 2).statusChangedAt()).isEqualTo(at(3));

        var down = apply(stillDegraded, failure(3), 3, 2);
        assertThat(down.status()).isEqualTo(DOWN);
        var stillDown = apply(down, failure(4), 3, 2);
        assertThat(stillDown).isEqualTo(new State(DOWN, 4, 0, at(4), null, at(4), 11L, at(3)));

        var recovering = apply(stillDown, success(5), 3, 2);
        assertThat(recovering).isEqualTo(new State(DOWN, 0, 1, at(5), at(5), at(4), 7L, at(3)));
        var interrupted = apply(recovering, failure(6), 3, 2);
        assertThat(interrupted).isEqualTo(new State(DOWN, 1, 0, at(6), at(5), at(6), 11L, at(3)));
        var restarted = apply(interrupted, success(7), 3, 2);
        assertThat(restarted.status()).isEqualTo(DOWN);
        assertThat(apply(restarted, success(8), 3, 2))
                .isEqualTo(new State(HEALTHY, 0, 2, at(8), at(8), at(6), 7L, at(8)));
    }

    @Test
    void thresholdsOfOneTakeEffectImmediately() {
        var down = apply(INITIAL, failure(1), 1, 1);
        assertThat(down.status()).isEqualTo(DOWN);
        assertThat(apply(down, success(2), 1, 1).status()).isEqualTo(HEALTHY);
    }

    @Test
    void diagnosticsAndPausedObservationsLeaveTargetStateUntouched() {
        var recovering = new State(DOWN, 0, 1, at(3), at(3), at(2), 7L, at(2));
        assertThat(apply(recovering, new HealthCheckOutcome(INTERNAL_FAILURE, null, 5,
                CAPACITY_EXCEEDED, null, at(4)), 3, 2)).isSameAs(recovering);
        assertThat(apply(recovering, new HealthCheckOutcome(SECURITY_REJECTED, null, 5,
                SECURITY_BLOCKED, null, at(5)), 3, 2)).isSameAs(recovering);

        var paused = new State(PAUSED, 0, 1, at(3), at(3), at(2), 7L, at(6));
        assertThat(apply(paused, success(7), 3, 2)).isSameAs(paused);
        assertThat(apply(paused, failure(8), 3, 2)).isSameAs(paused);
    }

    @Test
    void countersSaturateWithoutOverflow() {
        var healthy = new State(HEALTHY, 0, Integer.MAX_VALUE, at(1), at(1), null, 7L, at(1));
        var down = new State(DOWN, Integer.MAX_VALUE, 0, at(1), null, at(1), 11L, at(1));
        assertThat(apply(healthy, success(2), 3, 2).successes()).isEqualTo(Integer.MAX_VALUE);
        assertThat(apply(down, failure(2), 3, 2).failures()).isEqualTo(Integer.MAX_VALUE);
    }

    private static Instant at(int seconds) {
        return START.plusSeconds(seconds);
    }

    private static HealthCheckOutcome success(int seconds) {
        return new HealthCheckOutcome(SUCCESS, 200, 7, null, null, at(seconds));
    }

    private static HealthCheckOutcome failure(int seconds) {
        return new HealthCheckOutcome(TARGET_FAILURE, 503, 11, HTTP_ERROR, null, at(seconds));
    }
}
