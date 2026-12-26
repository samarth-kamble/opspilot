package com.opspilot.incident.messaging;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import javax.sql.DataSource;

import com.opspilot.incident.IncidentPostgresTest;
import com.opspilot.incident.messaging.InboxDeliveryFailure.Category;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringSerializer;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.*;

class AlertInboxTests extends IncidentPostgresTest {
    private static final String TOPIC = "test.incident.inbox.v1";
    private static final String GROUP = "test-incident-inbox-" + UUID.randomUUID();
    private static final String TENANT = "00000000-0000-4000-8000-000000000003";
    private static final String SERVICE = "00000000-0000-4000-8000-000000000005";
    private static final String KEY = TENANT + ":" + SERVICE;
    private static final KafkaContainer BROKER = new KafkaContainer("apache/kafka:4.1.1")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");

    static {
        BROKER.start();
        try (var admin = Admin.create(Map.of("bootstrap.servers", BROKER.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(TOPIC, 3, (short) 1))).all().get(15, TimeUnit.SECONDS);
        } catch (Exception failure) {
            BROKER.stop();
            throw new IllegalStateException("Could not provision isolated Kafka topic", failure);
        }
    }

    @DynamicPropertySource
    static void messaging(DynamicPropertyRegistry properties) {
        properties.add("spring.kafka.bootstrap-servers", BROKER::getBootstrapServers);
        properties.add("spring.kafka.consumer.group-id", () -> GROUP);
        properties.add("incident.kafka.topic", () -> TOPIC);
        properties.add("incident.kafka.consumer-enabled", () -> true);
    }

    @Autowired JdbcTemplate db;
    @Autowired DataSource dataSource;
    @Autowired AlertEventInbox inbox;
    @Autowired InboxBusinessProcessor processor;
    @Autowired AlertLifecycleDecoder decoder;
    @Autowired MeterRegistry metrics;
    @Autowired KafkaListenerEndpointRegistry registry;

    @Test
    void realListenerCommitsAfterDurableIngestionAndStopsBeforeMalformedOffset() throws Exception {
        String opened = fixture("opened");
        String resolved = fixture("resolved");
        UUID openingId = decoder.decode(KEY, opened.getBytes(UTF_8)).event().eventId();
        UUID resolvedId = decoder.decode(KEY, resolved.getBytes(UTF_8)).event().eventId();
        long incidents = count("incidents");
        long timeline = count("incident_timeline");
        var settings = Map.<String, Object>of("bootstrap.servers", BROKER.getBootstrapServers(),
                "key.serializer", StringSerializer.class, "value.serializer", StringSerializer.class,
                "acks", "all");
        var listener = registry.getListenerContainer("incident-alert-inbox");
        try (var producer = new KafkaProducer<String, String>(settings);
             var admin = Admin.create(Map.of("bootstrap.servers", BROKER.getBootstrapServers()))) {
            send(producer, resolved); // Historical resolution is accepted before any opening.
            send(producer, opened);
            send(producer, opened);
            send(producer, "{");
            send(producer, withNewId(opened, openingId));
            await(() -> !listener.isRunning());
            assertThat(admin.listConsumerGroupOffsets(GROUP).partitionsToOffsetAndMetadata()
                    .get(15, TimeUnit.SECONDS).get(new TopicPartition(TOPIC, 0)).offset()).isEqualTo(3);
            assertThat(db.queryForObject("""
                    SELECT count(*) FROM alert_event_inbox WHERE kafka_topic=? AND processing_status='PENDING'
                    """, Long.class, TOPIC)).isEqualTo(2);
            assertThat(db.queryForObject("SELECT kafka_offset FROM alert_event_inbox WHERE event_id=?",
                    Long.class, openingId)).isEqualTo(1);
            assertThat(db.queryForObject("SELECT kafka_offset FROM alert_event_inbox WHERE event_id=?",
                    Long.class, resolvedId)).isZero();
            var json = JsonMapper.builder().build();
            assertThat(json.readTree(db.queryForObject("SELECT event_envelope::text FROM alert_event_inbox WHERE event_id=?",
                    String.class, openingId))).isEqualTo(json.readTree(opened));
            assertThat(count("incidents")).isEqualTo(incidents);
            assertThat(count("incident_timeline")).isEqualTo(timeline);

            // Advance the durable business processor after proving receipt itself has no effects.
            for (int attempt = 0; attempt < 100 && processor.processOne(); attempt++) {
                // Stop when no eligible event remains.
            }
            assertThat(db.queryForObject("SELECT disposition FROM alert_event_inbox WHERE event_id=?",
                    String.class, openingId)).isEqualTo("CREATED");
            assertThat(db.queryForObject("SELECT disposition FROM alert_event_inbox WHERE event_id=?",
                    String.class, resolvedId)).isEqualTo("RESOLUTION_RECORDED");
            assertThat(db.queryForList("""
                    SELECT status FROM incidents WHERE organization_id=?
                    """, String.class, UUID.fromString(TENANT))).containsExactly("OPEN");
            assertThat(db.queryForObject("SELECT count(*) FROM incident_alerts WHERE organization_id=?",
                    Long.class, UUID.fromString(TENANT))).isEqualTo(1);
            assertThat(db.queryForList("SELECT event_type FROM incident_timeline WHERE organization_id=?",
                    String.class, UUID.fromString(TENANT))).containsExactlyInAnyOrder(
                    "INCIDENT_CREATED", "ALERT_LINKED", "ALERT_RESOLUTION_RECORDED");
        }
    }

    @Test
    void concurrentReplayRetainsFirstReceiptAndRejectsConflictingContent() throws Exception {
        String opening = fixture("opened");
        UUID fixtureId = decoder.decode(KEY, opening.getBytes(UTF_8)).event().eventId();
        UUID tenant = UUID.randomUUID();
        String key = tenant + ":" + SERVICE;
        String json = withNewId(opening, fixtureId).replace(TENANT, tenant.toString());
        var event = decoder.decode(key, json.getBytes(UTF_8));
        var ready = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                ready.await();
                return inbox.ingest(event, "test.concurrent", 0, 10);
            });
            var second = executor.submit(() -> {
                ready.await();
                return inbox.ingest(event, "test.concurrent", 0, 11);
            });
            ready.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(AlertEventInbox.Outcome.INSERTED, AlertEventInbox.Outcome.DUPLICATE);
        }
        var receipt = inbox.pending(tenant, 1).getFirst();
        assertThat(receipt.offset()).isIn(10L, 11L);
        assertThat(inbox.pending(UUID.randomUUID(), 1)).isEmpty();
        assertThatThrownBy(() -> inbox.pending(tenant, 101)).hasRootCauseInstanceOf(IllegalArgumentException.class);
        var conflicting = decoder.decode(key, json.replace("HIGH", "LOW").getBytes(UTF_8));
        assertThatThrownBy(() -> inbox.ingest(conflicting, "test.concurrent", 0, 12))
                .isInstanceOfSatisfying(InboxDeliveryFailure.class, f -> assertThat(f.category()).isEqualTo(Category.ID_CONFLICT));
        assertThat(inbox.pending(tenant, 1)).containsExactly(receipt);
        assertThatThrownBy(() -> db.update("UPDATE alert_event_inbox SET kafka_offset=12 WHERE event_id=?",
                receipt.eventId())).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    @Test
    void rollbackPreventsAckAndAckFailureCanReplayAfterCommit() throws Exception {
        String opening = fixture("opened");
        UUID fixtureId = decoder.decode(KEY, opening.getBytes(UTF_8)).event().eventId();
        byte[] json = withNewId(opening, fixtureId).getBytes(UTF_8);
        UUID id = decoder.decode(KEY, json).event().eventId();
        var listener = new AlertInboxListener(decoder, inbox, metrics);
        var invalidReceipt = new ConsumerRecord<>("test.rollback", 0, -1, KEY, json);
        var acknowledgements = new java.util.concurrent.atomic.AtomicInteger();
        assertThatThrownBy(() -> listener.receive(invalidReceipt, acknowledgements::incrementAndGet))
                .isInstanceOfSatisfying(InboxDeliveryFailure.class, f -> assertThat(f.category()).isEqualTo(Category.DATABASE));
        assertThat(acknowledgements.get()).isZero();
        assertThat(exists(id)).isFalse();
        var valid = new ConsumerRecord<>("test.rollback", 0, 1, KEY, json);
        assertThatThrownBy(() -> listener.receive(valid, () -> {
            assertThat(exists(id)).isTrue();
            throw new IllegalStateException("simulated commit-offset failure");
        })).isInstanceOfSatisfying(InboxDeliveryFailure.class, f -> assertThat(f.category()).isEqualTo(Category.ACKNOWLEDGEMENT));
        listener.receive(new ConsumerRecord<>("test.rollback", 0, 2, KEY, json), acknowledgements::incrementAndGet);
        assertThat(acknowledgements.get()).isOne();
        assertThat(db.queryForObject("SELECT kafka_offset FROM alert_event_inbox WHERE event_id=?", Long.class, id))
                .isEqualTo(1L);
    }

    @Test
    void v4PreservesPopulatedV3() {
        String schema = "inbox_upgrade";
        Flyway.configure().dataSource(dataSource).schemas(schema).target("3").load().migrate();
        db.update("""
                INSERT INTO inbox_upgrade.incidents(id, organization_id, title, severity, status, source, opened_at)
                VALUES (gen_random_uuid(), gen_random_uuid(), 'Existing incident', 'HIGH', 'OPEN', 'MANUAL', now())
                """);
        Flyway.configure().dataSource(dataSource).schemas(schema).load().migrate();
        assertThat(db.queryForObject("SELECT title FROM inbox_upgrade.incidents", String.class))
                .isEqualTo("Existing incident");
        assertThat(db.queryForObject("SELECT count(*) FROM inbox_upgrade.alert_event_inbox", Long.class)).isZero();
    }

    private boolean exists(UUID id) {
        return Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS (SELECT 1 FROM alert_event_inbox WHERE event_id=?)",
                Boolean.class, id));
    }

    private long count(String table) {
        return db.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }

    private static String withNewId(String json, UUID id) {
        return json.replace(id.toString(), UUID.randomUUID().toString());
    }

    static String fixture(String name) throws Exception {
        return Files.readString(Path.of("../../docs/contracts/alert-lifecycle/v1", name + ".json"));
    }

    private static void send(KafkaProducer<String, String> producer, String value) throws Exception {
        producer.send(new ProducerRecord<>(TOPIC, 0, KEY, value)).get(10, TimeUnit.SECONDS);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("Kafka listener stopped after the invalid record").isLessThan(end);
            Thread.sleep(50);
        }
    }
}
