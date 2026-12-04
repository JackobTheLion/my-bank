package ru.yandex.practicum.mybank.testsupport;

import lombok.Getter;
import lombok.Setter;
import ru.yandex.practicum.mybank.commons.event.NotificationEvent;
import ru.yandex.practicum.mybank.notifications.service.NotificationService;

import java.util.concurrent.atomic.AtomicInteger;

public class RetryNotificationService implements NotificationService {

    @Getter
    private final AtomicInteger attempts = new AtomicInteger();

    @Setter
    private volatile int failuresBeforeSuccess = 2;

    @Override
    public void notify(NotificationEvent event) {
        if (!"ivanov".equals(event.login())) {
            return;
        }
        if (attempts.incrementAndGet() <= failuresBeforeSuccess) {
            throw new IllegalStateException("Temporary notification failure");
        }
    }
}
