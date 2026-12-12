package ru.yandex.practicum.mybank.transfer.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.mybank.commons.event.NotificationEvent;
import ru.yandex.practicum.mybank.commons.event.PendingNotification;
import ru.yandex.practicum.mybank.commons.tracing.DeferredTracing;
import ru.yandex.practicum.mybank.transfer.service.OperationDeliveryService;
import ru.yandex.practicum.mybank.transfer.service.OperationJournalService;

import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class OperationDeliveryServiceImpl implements OperationDeliveryService {

    private final OperationJournalService outbox;
    private final KafkaTemplate<String, NotificationEvent> kafkaTemplate;
    private final DeferredTracing tracing;

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void deliverBatch() {
        List<PendingNotification> batch = outbox.findBatch();
        for (PendingNotification notification : batch) {
            tracing.run("money-notification.deliver", notification.traceparent(), () -> deliver(notification.event()));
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
            log.warn("Notification {} delivery interrupted", event.eventId());
            return;
        } catch (Exception exception) {
            outbox.postpone(event.eventId(), exception.toString());
            log.atWarn().addKeyValue("eventId", event.eventId())
                    .addKeyValue("errorType", exception.getClass().getSimpleName())
                    .log("Notification publishing postponed: {}", exception.getMessage());
            return;
        }
        outbox.markSent(event.eventId());
    }
}
