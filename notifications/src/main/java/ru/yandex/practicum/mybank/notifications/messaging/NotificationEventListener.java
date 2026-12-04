package ru.yandex.practicum.mybank.notifications.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;

public interface NotificationEventListener {

    void receive(String payload) throws JsonProcessingException;
}
