package ru.yandex.practicum.mybank.accounts.service;

import ru.yandex.practicum.mybank.commons.event.PendingNotification;

import java.util.List;
import java.util.UUID;

public interface ProfileNotificationOutboxService {

    List<PendingNotification> findBatch();

    void markSent(UUID notificationId);

    void postpone(UUID notificationId, String error);
}
