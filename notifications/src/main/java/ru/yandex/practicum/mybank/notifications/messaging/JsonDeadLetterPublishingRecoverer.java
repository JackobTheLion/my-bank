package ru.yandex.practicum.mybank.notifications.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.Headers;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.support.KafkaHeaders;
import ru.yandex.practicum.mybank.notifications.dto.DeadLetterNotification;
import ru.yandex.practicum.mybank.notifications.exception.NotificationDeliveryException;

import java.nio.charset.StandardCharsets;

@Slf4j
public class JsonDeadLetterPublishingRecoverer extends DeadLetterPublishingRecoverer {

    private final MeterRegistry metrics;

    public JsonDeadLetterPublishingRecoverer(
            KafkaTemplate<Object, Object> template, String deadLetterTopic, MeterRegistry metrics
    ) {
        super(template, (record, exception) -> new TopicPartition(deadLetterTopic, record.partition()));
        this.metrics = metrics;
    }

    @Override
    public void accept(ConsumerRecord<?, ?> record, Consumer<?, ?> consumer, Exception exception) {
        super.accept(record, consumer, exception);
        String reason = "PROCESSING_FAILED";
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof NotificationDeliveryException failure) {
                metrics.counter("bank.notifications.delivery.failures", "login", failure.getLogin()).increment();
                reason = "DELIVERY_FAILED";
                break;
            }
            if (cause instanceof JsonProcessingException) {
                reason = "JSON_READ_FAILED";
                break;
            }
            if (cause instanceof ConstraintViolationException) {
                reason = "VALIDATION_FAILED";
                break;
            }
        }
        log.atError().addKeyValue("reason", reason)
                .addKeyValue("topic", record.topic())
                .addKeyValue("partition", record.partition())
                .addKeyValue("offset", record.offset())
                .log("Error parsing record: {}", exception.getMessage());
    }

    @Override
    protected ProducerRecord<Object, Object> createProducerRecord(
            ConsumerRecord<?, ?> record,
            TopicPartition destination,
            Headers headers,
            byte[] key,
            byte[] value
    ) {
        ProducerRecord<Object, Object> original = super.createProducerRecord(record, destination, headers, key, value);
        Header errorHeader = headers.lastHeader(KafkaHeaders.DLT_EXCEPTION_MESSAGE);
        String error = errorHeader == null ? null : new String(errorHeader.value(), StandardCharsets.UTF_8);
        DeadLetterNotification notification = new DeadLetterNotification(
                (String) record.value(), error, record.topic(), record.partition(), record.offset());
        return new ProducerRecord<>(original.topic(), original.partition(), original.timestamp(),
                original.key(), notification, original.headers());
    }

}
