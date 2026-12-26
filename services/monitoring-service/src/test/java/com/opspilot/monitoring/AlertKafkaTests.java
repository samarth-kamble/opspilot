package com.opspilot.monitoring;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.opspilot.monitoring.messaging.AlertLifecycleKafka;
import com.opspilot.monitoring.outbox.AlertEvent;
import com.opspilot.monitoring.support.MonitoringPostgresTest;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@TestPropertySource(properties = {"monitoring.identity.service-token=", "spring.kafka.bootstrap-servers=127.0.0.1:1"})
class AlertKafkaTests extends MonitoringPostgresTest {
    private static final Path ROOT = Path.of("../..").toAbsolutePath().normalize();
    private static final String TOPIC = "test.alert.lifecycle.v1";
    private final JsonMapper json = JsonMapper.builder().build();

    @Autowired
    private KafkaProperties kafka;

    @Test
    void provisionsAndTransportsBothEventsWithStableServiceAffinity() throws Exception {
        try (var broker = new KafkaContainer("apache/kafka:4.1.1")
                .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false")) {
            broker.start();
            broker.copyFileToContainer(MountableFile.forHostPath(
                    ROOT.resolve("infrastructure/docker/kafka/provision-alert-lifecycle.sh")), "/tmp/provision.sh");
            for (int run = 0; run < 2; run++) {
                var result = broker.execInContainer("env", "KAFKA_ADMIN_BOOTSTRAP_SERVERS=localhost:9093",
                        "ALERT_LIFECYCLE_TOPIC=" + TOPIC, "sh", "/tmp/provision.sh", "--inside");
                assertThat(result.getExitCode()).as(result.getStdout() + result.getStderr()).isZero();
            }
            roundTrip(broker.getBootstrapServers());
        }
    }

    private void roundTrip(String servers) throws Exception {
        var settings = new HashMap<>(kafka.buildProducerProperties());
        settings.put("bootstrap.servers", servers);
        var files = List.of("opened.json", "resolved.json");
        var fixtures = ROOT.resolve("docs/contracts/alert-lifecycle/v1");
        try (var producer = new KafkaProducer<String, AlertEvent>(settings);
             var consumer = new KafkaConsumer<String, byte[]>(Map.of("bootstrap.servers", servers,
                     "enable.auto.commit", false, "allow.auto.create.topics", false,
                     "key.deserializer", StringDeserializer.class, "value.deserializer", ByteArrayDeserializer.class))) {
            var partitions = consumer.partitionsFor(TOPIC, Duration.ofSeconds(10)).stream()
                    .map(p -> new TopicPartition(TOPIC, p.partition())).toList();
            assertThat(partitions).hasSize(3);
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            for (String file : files) {
                var node = json.readTree(fixtures.resolve(file).toFile());
                var type = AlertEvent.Type.valueOf(node.get("eventType").asString());
                AlertEvent.Payload payload = switch (type) {
                    case ALERT_OPENED -> json.treeToValue(node.get("payload"), AlertEvent.OpenedV1.class);
                    case ALERT_RESOLVED -> json.treeToValue(node.get("payload"), AlertEvent.ResolvedV1.class);
                };
                var event = new AlertEvent(UUID.fromString(node.get("eventId").asString()), type, 1,
                        UUID.fromString(node.get("organizationId").asString()), AlertEvent.Aggregate.ALERT,
                        UUID.fromString(node.get("aggregateId").asString()), Instant.parse(node.get("occurredAt").asString()),
                        payload);
                var key = AlertLifecycleKafka.partitionKey(event);
                assertThat(key).isEqualTo("00000000-0000-4000-8000-000000000003:00000000-0000-4000-8000-000000000005");
                producer.send(new ProducerRecord<>(TOPIC, key, event)).get(20, TimeUnit.SECONDS);
            }
            var records = new ArrayList<ConsumerRecord<String, byte[]>>();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (records.size() < 2 && System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(records::add);
            }
            assertThat(records).hasSize(2);
            assertThat(records.getFirst().partition()).isEqualTo(records.getLast().partition());
            for (int i = 0; i < files.size(); i++) {
                assertThat(records.get(i).headers()).isEmpty();
                assertThat(json.readTree(records.get(i).value())).isEqualTo(json.readTree(fixtures.resolve(files.get(i)).toFile()));
            }
        }
    }
}
