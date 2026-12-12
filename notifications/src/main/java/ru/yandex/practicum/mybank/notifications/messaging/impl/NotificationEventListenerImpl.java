package ru.yandex.practicum.mybank.notifications.messaging.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import ru.yandex.practicum.mybank.commons.event.NotificationEvent;
import ru.yandex.practicum.mybank.notifications.exception.NotificationDeliveryException;
import ru.yandex.practicum.mybank.notifications.messaging.NotificationEventListener;
import ru.yandex.practicum.mybank.notifications.service.NotificationService;

import java.util.List;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class NotificationEventListenerImpl implements NotificationEventListener {

    private final List<NotificationService> notificationServices;
    private final Validator validator;
    private final ObjectMapper objectMapper;

    @Override
    @KafkaListener(id = "notification-events", topics = "${notifications.topic}", idIsGroup = false)
    public void receive(String payload) throws JsonProcessingException {
        NotificationEvent event = objectMapper.readValue(payload, NotificationEvent.class);
        Set<ConstraintViolation<NotificationEvent>> violations = validator.validate(event);
        if (!violations.isEmpty()) {
            throw new ConstraintViolationException(violations);
        }
        try {
            notificationServices.forEach(notificationService -> notificationService.notify(event));
        } catch (RuntimeException exception) {
            throw new NotificationDeliveryException(event.login(), exception);
        }
    }
}
