package ru.yandex.practicum.mybank.notifications;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import ru.yandex.practicum.mybank.testsupport.NotificationIntegrationApplications;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Testcontainers
class NotificationsArtifactIT {

    @Container
    private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.2");

    @TempDir
    private Path temporary;

    @Test
    void packagedWorkerConsumesJsonWithOnlyItsRuntimeDependencies() throws Exception {
        String topic = "artifact-" + UUID.randomUUID();
        String group = "artifact-notifications-" + UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        Properties properties = new Properties();
        NotificationIntegrationApplications.applicationProperties(NotificationsApplication.class)
                .forEach((key, value) -> properties.setProperty(key, value.toString()));
        Path configuration = temporary.resolve("application.properties");
        try (OutputStream output = Files.newOutputStream(configuration)) {
            properties.store(output, "Production worker configuration");
        }
        Path log = temporary.resolve("worker.log");
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()));
             KafkaProducer<String, String> producer = new KafkaProducer<>(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()),
                     new StringSerializer(), new StringSerializer())) {
            admin.createTopics(List.of(new NewTopic(topic, 1, (short) 1))).all().get(10, TimeUnit.SECONDS);
            Process worker = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Xmx256m", "-jar", "target/notifications.jar",
                    "--spring.config.location=" + configuration.toUri(),
                    "--spring.kafka.bootstrap-servers=" + KAFKA.getBootstrapServers(), "--notifications.topic=" + topic,
                    "--spring.kafka.consumer.group-id=" + group).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            try {
                producer.send(new ProducerRecord<>(topic, eventId.toString(), """
                        {"eventId":"%s","eventType":"PROFILE_UPDATED","occurredAt":"2026-01-01T10:00:00Z",
                         "login":"artifact-user"}
                        """.formatted(eventId))).get(10, TimeUnit.SECONDS);
                await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                    String output = Files.readString(log);
                    assertThat(worker.isAlive()).withFailMessage(output).isTrue();
                    assertThat(output).contains("eventId=" + eventId).doesNotContain("Tomcat started");
                    OffsetAndMetadata offset = admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata()
                            .get(5, TimeUnit.SECONDS).get(new TopicPartition(topic, 0));
                    assertThat(offset).isNotNull();
                    assertThat(offset.offset()).isEqualTo(1L);
                });
            } finally {
                worker.destroy();
                if (!worker.waitFor(10, TimeUnit.SECONDS)) {
                    worker.destroyForcibly();
                }
            }
        }
    }
}
