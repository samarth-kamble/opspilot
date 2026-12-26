package com.opspilot.monitoring.messaging;

import com.opspilot.monitoring.outbox.AlertEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.stereotype.Component;

@Component
public record AlertLifecycleKafka(String topic, boolean enabled) {
    @Autowired
    public AlertLifecycleKafka(@Value("${monitoring.kafka.topic}") String topic,
                               @Value("${monitoring.kafka.producer-enabled}") boolean enabled,
                               KafkaProperties kafka) {
        this(topic, enabled);
        if (kafka.getBootstrapServers().isEmpty() || kafka.getBootstrapServers().stream()
                .anyMatch(server -> !server.matches("[^\\s,]+:[1-9][0-9]{0,4}")
                        || Integer.parseInt(server.substring(server.lastIndexOf(':') + 1)) > 65535)) {
            throw new IllegalArgumentException("Invalid Kafka bootstrap servers");
        }
    }

    public AlertLifecycleKafka {
        if (!topic.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,248}")) {
            throw new IllegalArgumentException("Invalid alert lifecycle topic");
        }
    }

    public static String partitionKey(AlertEvent event) {
        return event.organizationId() + ":" + event.payload().serviceId();
    }
}
