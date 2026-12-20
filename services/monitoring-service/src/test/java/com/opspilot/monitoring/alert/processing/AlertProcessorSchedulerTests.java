package com.opspilot.monitoring.alert.processing;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AlertProcessorSchedulerTests {
    @Test
    void databaseFailureBacksOffAndReconciliationCanBeDisabled() {
        var projection = mock(AlertProjection.class);
        when(projection.processOne(1000,60000)).thenThrow(new IllegalStateException());
        var scheduler = new AlertProcessorScheduler(projection,new SimpleMeterRegistry(),25,1000,60000,1000,false,60000,100);
        scheduler.reconcile();
        scheduler.poll();
        scheduler.poll();
        verify(projection,times(1)).processOne(1000,60000);
        verifyNoMoreInteractions(projection);
    }

    @Test
    void competingTriggersDoNotOverlapAndBatchIsBounded() throws Exception {
        var projection = mock(AlertProjection.class);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(projection.processOne(1000,60000)).thenAnswer(call -> {
            started.countDown();
            assertThat(release.await(5,TimeUnit.SECONDS)).isTrue();
            return true;
        });
        var scheduler = new AlertProcessorScheduler(projection,new SimpleMeterRegistry(),2,1000,60000,1000,true,60000,10);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var work = pool.submit(scheduler::poll);
            try {
                assertThat(started.await(5,TimeUnit.SECONDS)).isTrue();
                scheduler.poll();
                scheduler.reconcile();
            } finally { release.countDown(); }
            work.get(5,TimeUnit.SECONDS);
        }
        verify(projection,times(2)).processOne(1000,60000);
        verifyNoMoreInteractions(projection);
    }
}
