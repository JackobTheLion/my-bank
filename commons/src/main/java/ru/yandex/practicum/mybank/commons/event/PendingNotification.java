package ru.yandex.practicum.mybank.commons.event;

public record PendingNotification(
        NotificationEvent event,
        String traceparent
) {
}
