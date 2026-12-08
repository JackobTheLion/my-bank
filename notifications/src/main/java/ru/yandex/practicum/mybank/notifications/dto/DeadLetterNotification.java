package ru.yandex.practicum.mybank.notifications.dto;

public record DeadLetterNotification(
        String payload,
        String error,
        String originalTopic,
        int originalPartition,
        long originalOffset
) {
}
