package ru.yandex.practicum.mybank.cash.service;

import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class OperationRecoveryJob {
    private final CashOperationService operationService;
    private final OperationDeliveryService deliveryService;

    @Scheduled(fixedDelayString = "${operations.poll-delay:PT5S}")
    public void recoverBatch() {
        operationService.recoverPending();
        deliveryService.deliverBatch();
    }
}
