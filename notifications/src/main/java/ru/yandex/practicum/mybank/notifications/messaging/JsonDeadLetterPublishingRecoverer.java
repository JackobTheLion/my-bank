package ru.yandex.practicum.mybank.notifications.messaging;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.Headers;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.support.KafkaHeaders;
import ru.yandex.practicum.mybank.notifications.dto.DeadLetterNotification;

import java.nio.charset.StandardCharsets;

public class JsonDeadLetterPublishingRecoverer extends DeadLetterPublishingRecoverer {

    public JsonDeadLetterPublishingRecoverer(KafkaTemplate<Object, Object> template, String deadLetterTopic) {
        super(template, (record, exception) -> new TopicPartition(deadLetterTopic, record.partition()));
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
