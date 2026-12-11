package ru.yandex.practicum.mybank.accounts;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import ru.yandex.practicum.mybank.commons.tracing.DeferredTracingConfiguration;

@SpringBootApplication
@Import(DeferredTracingConfiguration.class)
public class AccountsApplication {

    public static void main(String[] args) {
        SpringApplication.run(AccountsApplication.class, args);
    }
}
