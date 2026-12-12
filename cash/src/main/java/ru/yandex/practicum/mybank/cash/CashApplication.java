package ru.yandex.practicum.mybank.cash;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import ru.yandex.practicum.mybank.commons.tracing.DeferredTracingConfiguration;

@SpringBootApplication
@Import(DeferredTracingConfiguration.class)
public class CashApplication {

    public static void main(String[] args) {
        SpringApplication.run(CashApplication.class, args);
    }
}
