package ru.yandex.practicum.mybank.transfer.service;

import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class OperationRecoveryJob {
    private final TransferService operationService;
    private final OperationDeliveryService delivery;

    @Scheduled(fixedDelayString = "${operations.poll-delay:PT5S}")
    public void recoverBatch() {
        operationService.recoverPending();
        delivery.deliverBatch();
    }
}
