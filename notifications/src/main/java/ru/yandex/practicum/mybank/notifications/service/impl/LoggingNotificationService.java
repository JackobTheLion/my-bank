package ru.yandex.practicum.mybank.notifications.service.impl;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import ru.yandex.practicum.mybank.commons.event.NotificationEvent;
import ru.yandex.practicum.mybank.notifications.service.NotificationService;

@Slf4j
@Service
@ConditionalOnProperty(prefix = "notifications.logging", name = "enabled", havingValue = "true", matchIfMissing = true)
public class LoggingNotificationService implements NotificationService {

    @Override
    public void notify(NotificationEvent event) {
        log.atInfo().addKeyValue("eventId", event.eventId())
                .addKeyValue("eventType", event.eventType())
                .log("Notification received: login={}, type={}, eventId={}, occurredAt={}",
                        event.login(), event.eventType(), event.eventId(), event.occurredAt());
    }
}
