package ru.yandex.practicum.mybank.cash.service;

import ru.yandex.practicum.mybank.cash.model.RecordedMoneyOperation;
import ru.yandex.practicum.mybank.commons.event.PendingNotification;

import java.util.List;
import java.util.UUID;

public interface OperationJournalService {
    RecordedMoneyOperation findOrRegister(RecordedMoneyOperation operation);

    List<RecordedMoneyOperation> findPending();

    void markApplied(UUID operationId, long balance);

    boolean markRejected(UUID operationId, int status, String error);

    void postponePending(UUID operationId);

    List<PendingNotification> findBatch();

    void markSent(UUID operationId);

    void postpone(UUID operationId, String error);
}
