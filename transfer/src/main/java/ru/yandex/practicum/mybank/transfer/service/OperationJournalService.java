package ru.yandex.practicum.mybank.transfer.service;

import ru.yandex.practicum.mybank.commons.event.NotificationEvent;
import ru.yandex.practicum.mybank.transfer.model.RecordedMoneyOperation;

import java.util.List;
import java.util.UUID;

public interface OperationJournalService {
    void register(RecordedMoneyOperation operation);

    List<NotificationEvent> findBatch();

    void markSent(UUID operationId);

    void postpone(UUID operationId, String error);
}
