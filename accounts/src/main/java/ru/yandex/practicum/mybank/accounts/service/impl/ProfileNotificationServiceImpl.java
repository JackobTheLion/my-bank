package ru.yandex.practicum.mybank.accounts.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.mybank.accounts.service.ProfileNotificationOutboxService;
import ru.yandex.practicum.mybank.accounts.service.ProfileNotificationService;
import ru.yandex.practicum.mybank.commons.event.NotificationEvent;
import ru.yandex.practicum.mybank.commons.event.PendingNotification;
import ru.yandex.practicum.mybank.commons.tracing.DeferredTracing;

import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class ProfileNotificationServiceImpl implements ProfileNotificationService {

    private final ProfileNotificationOutboxService outbox;
    private final KafkaTemplate<String, NotificationEvent> kafkaTemplate;
    private final DeferredTracing tracing;

    @Override
    @Scheduled(fixedDelayString = "${accounts.notifications.poll-delay:PT5S}")
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void deliverBatch() {
        List<PendingNotification> batch = outbox.findBatch();
        for (PendingNotification notification : batch) {
            tracing.run("profile-notification.deliver", notification.traceparent(), () -> deliver(notification.event()));
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
        }
    }

    private void deliver(NotificationEvent event) {
        try {
            kafkaTemplate.sendDefault(event.eventId().toString(), event)
                    .get(10, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            outbox.postpone(event.eventId(), "Delivery interrupted");
            log.warn("Profile notification {} delivery interrupted", event.eventId());
            return;
        } catch (Exception exception) {
            outbox.postpone(event.eventId(), exception.toString());
            log.atWarn().addKeyValue("eventId", event.eventId())
                    .addKeyValue("errorType", exception.getClass().getSimpleName())
                    .log("Profile notification publishing postponed");
            return;
        }
        outbox.markSent(event.eventId());
    }
}
