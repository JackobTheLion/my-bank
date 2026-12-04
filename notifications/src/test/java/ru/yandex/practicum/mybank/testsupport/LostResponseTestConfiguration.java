package ru.yandex.practicum.mybank.testsupport;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import ru.yandex.practicum.mybank.cash.service.impl.CashAccountsOperationClient;

@TestConfiguration(proxyBeanMethods = false)
public class LostResponseTestConfiguration {
    @Bean
    @Primary
    public LostAccountsResponseClient lostResponseClient(CashAccountsOperationClient delegate) {
        return new LostAccountsResponseClient(delegate);
    }
}
