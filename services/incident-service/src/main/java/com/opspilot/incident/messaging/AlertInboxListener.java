package com.opspilot.incident.messaging;

import java.time.Duration;
import java.sql.SQLException;

import com.opspilot.incident.messaging.InboxDeliveryFailure.Category;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.util.backoff.BackOffExecution;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.ContainerPostProcessor;
import org.springframework.kafka.listener.AbstractMessageListenerContainer;
import org.springframework.kafka.listener.CommonContainerStoppingErrorHandler;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

@Component
@EnableConfigurationProperties(InboxRecoverySettings.class)
@ConditionalOnProperty(name = "incident.kafka.consumer-enabled", havingValue = "true")
class AlertInboxListener {
    private static final String METRIC = "incident.inbox.";
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(AlertInboxListener.class);
    private final AlertLifecycleDecoder decoder;
    private final AlertEventInbox inbox;
    private final MeterRegistry metrics;
    private final InboxRecoverySettings settings;
    private final AlertDeadLetters deadLetters;

    AlertInboxListener(AlertLifecycleDecoder decoder, AlertEventInbox inbox, MeterRegistry metrics,
            InboxRecoverySettings settings, KafkaTemplate<Object, Object> kafka, AlertLifecycleKafka lifecycle) {
        if (settings.deadLetterTopic().equals(lifecycle.topic())) {
            throw new IllegalArgumentException("Inbox dead-letter topic must differ from the source topic");
        }
        this.settings = settings;
        this.deadLetters = new AlertDeadLetters(kafka, settings.deadLetterTopic());
        this.decoder = decoder;
        this.inbox = inbox;
        this.metrics = metrics;
    }

    @Bean
    static CommonErrorHandler inboxStoppingErrorHandler() {
        return new CommonContainerStoppingErrorHandler() {
            @Override
            public boolean isAckAfterHandle() {
                return false;
            }
        };
    }

    @Bean
    static ContainerPostProcessor<String, byte[], AbstractMessageListenerContainer<String, byte[]>> inboxOffsets() {
        return container -> {
            var offsets = container.getContainerProperties();
            offsets.setAsyncAcks(false);
            offsets.setSyncCommits(true);
            offsets.setSyncCommitTimeout(Duration.ofSeconds(2));
            offsets.setCommitRetries(0);
        };
    }

    @KafkaListener(id = "incident-alert-inbox", idIsGroup = false, topics = "#{@alertLifecycleKafka.topic()}",
            concurrency = "1", autoStartup = "true", batch = "false", ackMode = "MANUAL_IMMEDIATE",
            properties = {"enable.auto.commit=false", "max.poll.records=1"}, containerPostProcessor = "inboxOffsets")
    void receive(ConsumerRecord<String, byte[]> record, Acknowledgment acknowledgment) {
        metrics.counter(METRIC + "received").increment();
        var sample = Timer.start(metrics);
        AlertLifecycleDecoder.Validated validated = null;
        var backoff = settings.backoff().start();
        int attempts = 1;
        try {
            try {
                validated = decoder.decode(record.key(), record.value());
                while (true) {
                    try {
                        var outcome = inbox.ingest(validated, record.topic(), record.partition(), record.offset());
                        metrics.counter(METRIC + "durable", "outcome", outcome.name()).increment();
                        LOG.debug("Inbox ingestion event_id={} outcome={}", validated.event().eventId(), outcome);
                        break;
                    } catch (InboxDeliveryFailure conflict) {
                        throw conflict;
                    } catch (RuntimeException infrastructure) {
                        if (!retryable(infrastructure)) throw new InboxDeliveryFailure(Category.DATABASE);
                        long delay = backoff.nextBackOff();
                        if (delay == BackOffExecution.STOP) {
                            metrics.counter(METRIC + "retries.exhausted").increment();
                            throw new InboxDeliveryFailure(Category.DATABASE);
                        }
                        metrics.counter(METRIC + "retries").increment();
                        waitForRetry(delay);
                        attempts++;
                    }
                }
            } catch (InboxDeliveryFailure failure) {
                if (!permanent(failure.category())) throw failure;
                metrics.counter(METRIC + "failures", "category", failure.category().name()).increment();
                deadLetters.publish(record, validated == null ? null : validated.event().eventId(),
                        failure.category(), attempts);
                metrics.counter(METRIC + "deadletter.confirmed").increment();
            }
            try {
                acknowledgment.acknowledge();
            } catch (RuntimeException failure) {
                throw new InboxDeliveryFailure(Category.ACKNOWLEDGEMENT);
            }
        } catch (InboxDeliveryFailure failure) {
            metrics.counter(METRIC + "failures", "category", failure.category().name()).increment();
            metrics.counter(METRIC + "stops").increment();
            LOG.warn("Inbox ingestion event_id={} outcome=stopped failure_category={}",
                    validated == null ? null : validated.event().eventId(), failure.category());
            throw failure;
        } finally {
            sample.stop(metrics.timer(METRIC + "ingestion.latency"));
        }
    }

    private static boolean permanent(Category category) {
        return switch (category) {
            case MALFORMED, UNSUPPORTED, KEY_MISMATCH, ID_CONFLICT -> true;
            default -> false;
        };
    }

    private static boolean retryable(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof TransientDataAccessException
                    || cause instanceof org.springframework.jdbc.CannotGetJdbcConnectionException) return true;
            if (cause instanceof SQLException sql && sql.getSQLState() != null) {
                String state = sql.getSQLState();
                if (state.startsWith("08") || state.startsWith("40")
                        || state.equals("55P03") || state.equals("57P01")) return true;
            }
        }
        return false;
    }

    private static void waitForRetry(long delay) {
        try {
            Thread.sleep(delay);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new InboxDeliveryFailure(Category.DATABASE);
        }
    }
}
