package ru.yandex.practicum.mybank.transfer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import ru.yandex.practicum.mybank.commons.tracing.DeferredTracingConfiguration;

@SpringBootApplication
@Import(DeferredTracingConfiguration.class)
public class TransferApplication {

    public static void main(String[] args) {
        SpringApplication.run(TransferApplication.class, args);
    }
}
