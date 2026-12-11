package com.opspilot.identity.email.service;

import java.util.concurrent.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.*;
import jakarta.annotation.PreDestroy;

/** Bounded, best-effort in-memory work; never a durable email queue. */
@Component
public class EmailTasks {
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(100), runnable -> {
                Thread thread = new Thread(runnable, "identity-email"); thread.setDaemon(true); return thread;
            }, new ThreadPoolExecutor.AbortPolicy());
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(EmailTasks.class);

    public void submit(Runnable task) {
        executor.execute(() -> {
            try { task.run(); }
            catch (RuntimeException failure) { LOG.warn("Identity email work failed; request replacement if needed."); }
        });
    }
    public void afterCommit(Runnable task) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Email scheduling requires a transaction.");
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try { submit(task); }
                catch (RejectedExecutionException full) { LOG.warn("Identity email queue full; request replacement if needed."); }
            }
        });
    }
    @PreDestroy public void stop() { executor.shutdownNow(); }
}
