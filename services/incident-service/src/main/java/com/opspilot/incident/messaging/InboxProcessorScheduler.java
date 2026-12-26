package com.opspilot.incident.messaging;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "incident.inbox.enabled", havingValue = "true")
class InboxProcessorScheduler {
    private final InboxBusinessProcessor processor;
    private final InboxProcessingSettings settings;

    InboxProcessorScheduler(InboxBusinessProcessor processor, InboxProcessingSettings settings) {
        this.processor = processor;
        this.settings = settings;
    }

    @Scheduled(fixedDelayString = "${incident.inbox.poll-ms}")
    void poll() {
        for (int count = 0; count < settings.batchSize() && processor.processOne(); count++) {
            // Each event commits before selecting the next one.
        }
    }
}
