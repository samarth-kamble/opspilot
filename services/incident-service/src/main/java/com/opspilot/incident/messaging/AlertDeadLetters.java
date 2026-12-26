package com.opspilot.incident.messaging;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.core.KafkaTemplate;

final class AlertDeadLetters {
    record Diagnostic(int schemaVersion, String deadLetterId, String sourceTopic, int sourcePartition,
                      long sourceOffset, UUID originalEventId, InboxDeliveryFailure.Category category,
                      Instant failedAt, int attempts, String payloadSha256) {}

    private final KafkaTemplate<Object, Object> kafka;
    private final String topic;

    AlertDeadLetters(KafkaTemplate<Object, Object> kafka, String topic) {
        this.kafka = kafka;
        this.topic = topic;
    }

    void publish(ConsumerRecord<String, byte[]> record, UUID validatedId,
                 InboxDeliveryFailure.Category category, int attempts) {
        var id = record.topic() + ":" + record.partition() + ":" + record.offset();
        var diagnostic = new Diagnostic(1, id, record.topic(), record.partition(), record.offset(),
                validatedId, category, Instant.now(), attempts, digest(record.value()));
        try {
            kafka.send(topic, id, diagnostic).get(15, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new InboxDeliveryFailure(InboxDeliveryFailure.Category.DEAD_LETTER);
        } catch (ExecutionException | TimeoutException | RuntimeException failure) {
            throw new InboxDeliveryFailure(InboxDeliveryFailure.Category.DEAD_LETTER);
        }
    }

    private static String digest(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value == null ? new byte[0] : value));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }
}
