package ru.yandex.practicum.mybank.notifications.config;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;
import ru.yandex.practicum.mybank.notifications.messaging.JsonDeadLetterPublishingRecoverer;

import java.time.Duration;
import java.util.Map;

@Configuration(proxyBeanMethods = false)
public class NotificationKafkaConfiguration {

    @Bean
    public DefaultErrorHandler notificationErrorHandler(
            KafkaTemplate<Object, Object> template,
            @Value("${notifications.dead-letter-topic}") String deadLetterTopic,
            MeterRegistry metrics
    ) {
        JsonDeadLetterPublishingRecoverer recoverer = new JsonDeadLetterPublishingRecoverer(template, deadLetterTopic, metrics);
        recoverer.setFailIfSendResultIsError(true);
        recoverer.setWaitForSendResultTimeout(Duration.ofSeconds(10));
        DefaultErrorHandler errorHandler = new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 2L));
        errorHandler.setClassifications(Map.of(), true);
        errorHandler.setResetStateOnExceptionChange(false);
        return errorHandler;
    }
}
