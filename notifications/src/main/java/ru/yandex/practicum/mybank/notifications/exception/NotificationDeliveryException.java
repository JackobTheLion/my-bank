package ru.yandex.practicum.mybank.notifications.exception;

import lombok.Getter;

@Getter
public class NotificationDeliveryException extends RuntimeException {

    private final String login;

    public NotificationDeliveryException(String login, RuntimeException cause) {
        super(cause.getMessage(), cause);
        this.login = login;
    }
}
