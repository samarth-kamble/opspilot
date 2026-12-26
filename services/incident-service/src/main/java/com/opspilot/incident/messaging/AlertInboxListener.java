package com.opspilot.incident.messaging;

import java.time.Duration;

import com.opspilot.incident.messaging.InboxDeliveryFailure.Category;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.ContainerPostProcessor;
import org.springframework.kafka.listener.AbstractMessageListenerContainer;
import org.springframework.kafka.listener.CommonContainerStoppingErrorHandler;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "incident.kafka.consumer-enabled", havingValue = "true")
class AlertInboxListener {
    private static final String METRIC = "incident.inbox.";
    private final AlertLifecycleDecoder decoder;
    private final AlertEventInbox inbox;
    private final MeterRegistry metrics;

    AlertInboxListener(AlertLifecycleDecoder decoder, AlertEventInbox inbox, MeterRegistry metrics) {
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
            properties = "enable.auto.commit=false", containerPostProcessor = "inboxOffsets")
    void receive(ConsumerRecord<String, byte[]> record, Acknowledgment acknowledgment) {
        metrics.counter(METRIC + "received").increment();
        var sample = Timer.start(metrics);
        try {
            var event = decoder.decode(record.key(), record.value());
            AlertEventInbox.Outcome outcome;
            try {
                outcome = inbox.ingest(event, record.topic(), record.partition(), record.offset());
            } catch (InboxDeliveryFailure conflict) {
                throw conflict;
            } catch (RuntimeException failure) {
                throw new InboxDeliveryFailure(Category.DATABASE);
            }
            metrics.counter(METRIC + "durable", "outcome", outcome.name()).increment();
            try {
                acknowledgment.acknowledge();
            } catch (RuntimeException failure) {
                throw new InboxDeliveryFailure(Category.ACKNOWLEDGEMENT);
            }
        } catch (InboxDeliveryFailure failure) {
            metrics.counter(METRIC + "failures", "category", failure.category().name()).increment();
            throw failure;
        } finally {
            sample.stop(metrics.timer(METRIC + "ingestion.latency"));
        }
    }
}
