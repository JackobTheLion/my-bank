package ru.yandex.practicum.mybank.notifications.service;

import ru.yandex.practicum.mybank.commons.event.NotificationEvent;

public interface NotificationService {

    void notify(NotificationEvent event);
}
