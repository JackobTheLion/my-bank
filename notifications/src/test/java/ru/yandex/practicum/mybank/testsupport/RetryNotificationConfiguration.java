package ru.yandex.practicum.mybank.testsupport;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@TestConfiguration(proxyBeanMethods = false)
public class RetryNotificationConfiguration {

    @Bean
    public RetryNotificationService retryNotificationService() {
        return new RetryNotificationService();
    }
}
