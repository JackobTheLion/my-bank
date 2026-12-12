package ru.yandex.practicum.mybank.notifications;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.RetryListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import ru.yandex.practicum.mybank.accounts.model.ProfileNotification;
import ru.yandex.practicum.mybank.accounts.repository.ProfileNotificationRepository;
import ru.yandex.practicum.mybank.accounts.service.AccountService;
import ru.yandex.practicum.mybank.accounts.service.ProfileNotificationService;
import ru.yandex.practicum.mybank.commons.dto.AccountProfileRequest;
import ru.yandex.practicum.mybank.testsupport.NotificationIntegrationApplications;
import ru.yandex.practicum.mybank.testsupport.RetryNotificationConfiguration;
import ru.yandex.practicum.mybank.testsupport.RetryNotificationService;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class ProfileNotificationKafkaIntegrationTest {

    private static final String DELIVERY_FAILURES = "bank.notifications.delivery.failures";

    @Container
    private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.2")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");

    @Test
    void deliversProfileEventsAndResumesAfterNotificationsRestarts(CapturedOutput output) throws Exception {
        String topic = "profile-events-" + UUID.randomUUID();
        String group = "notifications-" + UUID.randomUUID();
        try (Admin admin = admin();
             ConfigurableApplicationContext accounts = NotificationIntegrationApplications.accounts(KAFKA, topic)) {
            admin.createTopics(List.of(new NewTopic(topic, 1, (short) 1))).all().get(10, TimeUnit.SECONDS);
            ProfileNotification first = updateAndPublish(accounts, "Первое имя");
            String traceId = assertJsonContract(accounts.getBean(ObjectMapper.class), topic, first);

            try (ConfigurableApplicationContext notifications =
                         NotificationIntegrationApplications.notifications(KAFKA, topic, group)) {
                await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                    assertThat(output.getAll().lines()).anySatisfy(line -> assertThat(line)
                            .contains(traceId, "login=ivanov, type=PROFILE_UPDATED, eventId=" + first.getId()));
                    assertOffset(admin, group, topic, 1L);
                });
            }

            ProfileNotification second = updateAndPublish(accounts, "Второе имя");
            assertThat(output).doesNotContain("eventId=" + second.getId());
            try (ConfigurableApplicationContext restarted =
                         NotificationIntegrationApplications.notifications(KAFKA, topic, group)) {
                await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                    assertThat(output).contains("eventId=" + second.getId());
                    assertOffset(admin, group, topic, 2L);
                });
                assertThat(output.getAll().split("eventId=" + first.getId(), -1)).hasSize(2);
            }
        }
    }

    @Test
    void retriesTwiceAndSucceedsOnThirdAttempt() throws Exception {
        String topic = "profile-retry-" + UUID.randomUUID();
        String group = "notifications-retry-" + UUID.randomUUID();
        try (Admin admin = admin()) {
            createTopics(admin, topic, topic + ".dlt");
            try (ConfigurableApplicationContext accounts = NotificationIntegrationApplications.accounts(KAFKA, topic);
                 ConfigurableApplicationContext notifications = NotificationIntegrationApplications.notifications(
                         KAFKA, topic, group, RetryNotificationConfiguration.class)) {
                RetryNotificationService service = notifications.getBean(RetryNotificationService.class);
                updateAndPublish(accounts, "Повторная доставка");
                await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                    assertThat(service.getAttempts().get()).isEqualTo(3);
                    assertOffset(admin, group, topic, 1L);
                });
                assertThat(latestOffset(admin, topic + ".dlt")).isZero();
                assertThat(notifications.getBean(MeterRegistry.class).find(DELIVERY_FAILURES).counters()).isEmpty();
            }
        }
    }

    @Test
    void sendsFailedProcessingToConfiguredDeadLetterTopicAndContinues(CapturedOutput output) throws Exception {
        String topic = "profile-dlt-" + UUID.randomUUID();
        String deadLetterTopic = "profile-failures-" + UUID.randomUUID();
        String group = "notifications-dlt-" + UUID.randomUUID();
        UUID badId = UUID.randomUUID();
        UUID goodId = UUID.randomUUID();
        String badJson = """
                {
                  "login" : "ivanov",
                  "unrecognizedField" : "preserve this too",
                  "eventType" : "PROFILE_UPDATED",
                  "occurredAt" : "2026-01-01T10:00:00Z",
                  "eventId" : "%s"
                }
                """.formatted(badId);
        try (Admin admin = admin(); KafkaProducer<String, String> producer = producer()) {
            createTopics(admin, topic, deadLetterTopic);
            try (ConfigurableApplicationContext notifications = NotificationIntegrationApplications.notifications(
                    KAFKA, topic, deadLetterTopic, group, RetryNotificationConfiguration.class)) {
                RetryNotificationService service = notifications.getBean(RetryNotificationService.class);
                service.setFailuresBeforeSuccess(Integer.MAX_VALUE);
                producer.send(new ProducerRecord<>(topic, "bad", badJson)).get(10, TimeUnit.SECONDS);
                producer.send(new ProducerRecord<>(topic, "good", eventJson(goodId, "petrov"))).get(10, TimeUnit.SECONDS);
                await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                    assertThat(service.getAttempts().get()).isEqualTo(3);
                    assertOffset(admin, group, topic, 2L);
                    assertThat(output).contains("eventId=" + goodId);
                    assertThat(output).contains("Notification sent to DLT reason=\"DELIVERY_FAILED\" topic=\""
                            + topic + "\" partition=\"0\" offset=\"0\"");
                });
                ConsumerRecord<String, String> deadLetter = readDeadLetter(deadLetterTopic);
                assertThat(deadLetter.key()).isEqualTo("bad");
                assertThat(new ObjectMapper().readTree(deadLetter.value()).path("payload").asText()).isEqualTo(badJson);
                assertDeadLetterHeaders(deadLetter, topic);
                assertThat(latestOffset(admin, deadLetterTopic)).isEqualTo(1L);
                assertThat(notifications.getBean(MeterRegistry.class)
                        .get(DELIVERY_FAILURES).tag("login", "ivanov").counter().count()).isEqualTo(1);
            }
        }
    }

    private ProfileNotification updateAndPublish(ConfigurableApplicationContext accounts, String name) {
        accounts.getBean(AccountService.class).updateProfile("ivanov",
                new AccountProfileRequest(name, LocalDate.of(2001, 1, 1)));
        ProfileNotificationRepository repository = accounts.getBean(ProfileNotificationRepository.class);
        ProfileNotification pending = repository.findAll().stream()
                .filter(notification -> notification.getSentAt() == null).findFirst().orElseThrow();
        accounts.getBean(ProfileNotificationService.class).deliverBatch();
        ProfileNotification sent = repository.findById(pending.getId()).orElseThrow();
        assertThat(sent.getSentAt()).isNotNull();
        return sent;
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{broken-json|JSON_READ_FAILED",
            "{\"eventId\":\"11111111-1111-4111-8111-111111111111\",\"eventType\":\"PROFILE_UPDATED\","
                    + "\"occurredAt\":\"2026-01-01T10:00:00Z\",\"login\":\"\"}|VALIDATION_FAILED"
    })
    void sendsMalformedOrInvalidEventToDeadLetterAndContinues(String badJson, String reason, CapturedOutput output) throws Exception {
        String topic = "profile-invalid-" + UUID.randomUUID();
        String group = "notifications-invalid-" + UUID.randomUUID();
        UUID goodId = UUID.randomUUID();
        try (Admin admin = admin(); KafkaProducer<String, String> producer = producer()) {
            createTopics(admin, topic, topic + ".dlt");
            try (ConfigurableApplicationContext notifications =
                         NotificationIntegrationApplications.notifications(KAFKA, topic, group)) {
                AtomicInteger failures = new AtomicInteger();
                notifications.getBean(DefaultErrorHandler.class).setRetryListeners(
                        (record, exception, attempt) -> failures.incrementAndGet());
                producer.send(new ProducerRecord<>(topic, "bad", badJson)).get(10, TimeUnit.SECONDS);
                producer.send(new ProducerRecord<>(topic, "good", eventJson(goodId, "petrov"))).get(10, TimeUnit.SECONDS);
                await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                    assertThat(failures.get()).isEqualTo(3);
                    assertOffset(admin, group, topic, 2L);
                    assertThat(output).contains("eventId=" + goodId);
                    assertThat(output).contains("Notification sent to DLT reason=\"" + reason + "\" topic=\"" + topic
                            + "\" partition=\"0\" offset=\"0\"");
                });
                ConsumerRecord<String, String> deadLetter = readDeadLetter(topic + ".dlt");
                assertThat(deadLetter.key()).isEqualTo("bad");
                assertThat(new ObjectMapper().readTree(deadLetter.value()).path("payload").asText()).isEqualTo(badJson);
                assertDeadLetterHeaders(deadLetter, topic);
                assertThat(latestOffset(admin, topic + ".dlt")).isEqualTo(1L);
                assertThat(notifications.getBean(MeterRegistry.class).find(DELIVERY_FAILURES).counters()).isEmpty();
            }
        }
    }

    @Test
    void doesNotCommitFailedRecordUntilDeadLetterPublishingSucceeds(CapturedOutput output) throws Exception {
        String topic = "profile-dlt-unavailable-" + UUID.randomUUID();
        String group = "notifications-dlt-unavailable-" + UUID.randomUUID();
        UUID goodId = UUID.randomUUID();
        try (Admin admin = admin(); KafkaProducer<String, String> producer = producer()) {
            admin.createTopics(List.of(new NewTopic(topic, 1, (short) 1))).all().get(10, TimeUnit.SECONDS);
            try (ConfigurableApplicationContext notifications =
                         NotificationIntegrationApplications.notifications(KAFKA, topic, group)) {
                RetryListener retries = mock(RetryListener.class);
                notifications.getBean(DefaultErrorHandler.class).setRetryListeners(retries);
                producer.send(new ProducerRecord<>(topic, "bad", "{broken-json")).get(10, TimeUnit.SECONDS);
                await().atMost(Duration.ofSeconds(45)).untilAsserted(() ->
                        verify(retries, atLeastOnce()).recoveryFailed(any(ConsumerRecord.class), any(), any()));
                OffsetAndMetadata offset = admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata()
                        .get(5, TimeUnit.SECONDS).get(new TopicPartition(topic, 0));
                assertThat(offset == null || offset.offset() == 0L).isTrue();
                admin.createTopics(List.of(new NewTopic(topic + ".dlt", 1, (short) 1))).all().get(10, TimeUnit.SECONDS);
                producer.send(new ProducerRecord<>(topic, "good", eventJson(goodId, "petrov"))).get(10, TimeUnit.SECONDS);
                await().atMost(Duration.ofSeconds(45)).untilAsserted(() -> {
                    assertOffset(admin, group, topic, 2L);
                    assertThat(output).contains("eventId=" + goodId);
                });
                assertThat(new ObjectMapper().readTree(readDeadLetter(topic + ".dlt").value()).path("payload").asText())
                        .isEqualTo("{broken-json");
            }
        }
    }

    private void createTopics(Admin admin, String topic, String deadLetterTopic) throws Exception {
        List<NewTopic> topics = List.of(new NewTopic(topic, 1, (short) 1), new NewTopic(deadLetterTopic, 1, (short) 1));
        admin.createTopics(topics).all().get(10, TimeUnit.SECONDS);
    }

    private KafkaProducer<String, String> producer() {
        return new KafkaProducer<>(Map.of("bootstrap.servers", KAFKA.getBootstrapServers(), "acks", "all"),
                new StringSerializer(), new StringSerializer());
    }

    private String eventJson(UUID eventId, String login) {
        return """
                {"eventId":"%s","eventType":"PROFILE_UPDATED","occurredAt":"2026-01-01T10:00:00Z","login":"%s"}
                """.formatted(eventId, login);
    }

    private ConsumerRecord<String, String> readDeadLetter(String deadLetterTopic) {
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(
                Map.of("bootstrap.servers", KAFKA.getBootstrapServers(), "enable.auto.commit", false),
                new StringDeserializer(), new StringDeserializer())) {
            consumer.assign(List.of(new TopicPartition(deadLetterTopic, 0)));
            consumer.seekToBeginning(consumer.assignment());
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (System.nanoTime() < deadline) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofSeconds(1));
                if (!records.isEmpty()) {
                    return records.iterator().next();
                }
            }
            throw new AssertionError("Dead-letter record was not received");
        }
    }

    private void assertDeadLetterHeaders(ConsumerRecord<String, String> record, String sourceTopic) throws Exception {
        JsonNode json = new ObjectMapper().readTree(record.value());
        assertThat(json.isObject()).isTrue();
        assertThat(json.size()).isEqualTo(5);
        assertThat(json.path("payload").isTextual()).isTrue();
        assertThat(json.path("error").asText()).isNotBlank();
        assertThat(json.path("originalTopic").asText()).isEqualTo(sourceTopic);
        assertThat(json.path("originalPartition").asInt()).isZero();
        assertThat(json.path("originalOffset").asLong()).isZero();
        assertThat(new String(record.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_TOPIC).value(), StandardCharsets.UTF_8))
                .isEqualTo(sourceTopic);
        assertThat(ByteBuffer.wrap(record.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_OFFSET).value()).getLong())
                .isZero();
        assertThat(record.headers().lastHeader(KafkaHeaders.DLT_EXCEPTION_FQCN)).isNotNull();
        assertThat(record.headers().lastHeader(KafkaHeaders.DLT_EXCEPTION_MESSAGE)).isNotNull();
    }

    private long latestOffset(Admin admin, String topic) throws Exception {
        TopicPartition partition = new TopicPartition(topic, 0);
        return admin.listOffsets(Map.of(partition, OffsetSpec.latest())).all().get(5, TimeUnit.SECONDS)
                .get(partition).offset();
    }

    private String assertJsonContract(ObjectMapper mapper, String topic, ProfileNotification expected) throws Exception {
        Map<String, Object> properties = Map.of("bootstrap.servers", KAFKA.getBootstrapServers(),
                "enable.auto.commit", false);
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(properties,
                new StringDeserializer(), new StringDeserializer())) {
            consumer.assign(List.of(new TopicPartition(topic, 0)));
            consumer.seekToBeginning(consumer.assignment());
            ConsumerRecords<String, String> records = consumer.poll(Duration.ofSeconds(15));
            assertThat(records.count()).isEqualTo(1);
            ConsumerRecord<String, String> record = records.iterator().next();
            assertThat(record.key()).isEqualTo(expected.getId().toString());
            assertThat(record.headers()).extracting(header -> header.key()).containsExactly("traceparent");
            String traceparent = new String(record.headers().lastHeader("traceparent").value(), StandardCharsets.UTF_8);
            assertThat(traceparent).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-0[01]");
            JsonNode json = mapper.readTree(record.value());
            assertThat(json.size()).isEqualTo(4);
            assertThat(json.path("eventId").asText()).isEqualTo(expected.getId().toString());
            assertThat(json.path("eventType").asText()).isEqualTo("PROFILE_UPDATED");
            assertThat(json.path("occurredAt").asText()).isEqualTo(expected.getCreatedAt().toString());
            assertThat(json.path("login").asText()).isEqualTo("ivanov");
            assertThat(json.has("schemaVersion")).isFalse();
            return traceparent.split("-")[1];
        }
    }

    private Admin admin() {
        return Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()));
    }

    private void assertOffset(Admin admin, String group, String topic, long expected) throws Exception {
        OffsetAndMetadata offset = admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata()
                .get(5, TimeUnit.SECONDS).get(new TopicPartition(topic, 0));
        assertThat(offset).isNotNull();
        assertThat(offset.offset()).isEqualTo(expected);
    }
}
