package ru.yandex.practicum.mybank.transfer.service.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.mybank.commons.event.PendingNotification;
import ru.yandex.practicum.mybank.transfer.exception.OperationRejectedException;
import ru.yandex.practicum.mybank.transfer.mapper.RecordedMoneyOperationMapper;
import ru.yandex.practicum.mybank.transfer.model.OperationStatus;
import ru.yandex.practicum.mybank.transfer.model.RecordedMoneyOperation;
import ru.yandex.practicum.mybank.transfer.repository.RecordedMoneyOperationRepository;
import ru.yandex.practicum.mybank.transfer.service.OperationJournalService;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OperationJournalServiceImpl implements OperationJournalService {
    private static final int BATCH_SIZE = 20;
    private static final Duration RETRY_DELAY = Duration.ofSeconds(30);

    private final RecordedMoneyOperationRepository repository;
    private final RecordedMoneyOperationMapper mapper;

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public RecordedMoneyOperation findOrRegister(RecordedMoneyOperation operation) {
        repository.insertPendingIfAbsent(operation.getId(), operation.getLogin(), operation.getRecipientLogin(),
                operation.getEventType().name(), operation.getAmount(), operation.getCreatedAt(), operation.getTraceparent());
        RecordedMoneyOperation recorded = repository.findById(operation.getId()).orElseThrow();
        if (!recorded.matches(operation)) {
            throw new OperationRejectedException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Operation ID is already used with different parameters");
        }
        return recorded;
    }

    @Override
    @Transactional(readOnly = true)
    public List<RecordedMoneyOperation> findPending() {
        return repository.findDue(OperationStatus.PENDING, Instant.now(), PageRequest.of(0, BATCH_SIZE));
    }

    @Override
    @Transactional
    public void markApplied(UUID operationId, long balance) {
        repository.markApplied(operationId, balance, Instant.now());
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean markRejected(UUID operationId, int status, String error) {
        return repository.markRejected(operationId, status, shorten(error)) > 0;
    }

    @Override
    @Transactional
    public void postponePending(UUID operationId) {
        repository.postponePending(operationId, Instant.now().plus(RETRY_DELAY));
    }

    @Override
    @Transactional(readOnly = true)
    public List<PendingNotification> findBatch() {
        return repository.findDue(OperationStatus.APPLIED, Instant.now(), PageRequest.of(0, BATCH_SIZE))
                .stream()
                .map(mapper::toPendingNotification)
                .toList();
    }

    @Override
    @Transactional
    public void markSent(UUID operationId) {
        repository.markSent(operationId, OperationStatus.SENT, Instant.now());
    }

    @Override
    @Transactional
    public void postpone(UUID operationId, String error) {
        repository.postpone(operationId, Instant.now().plus(RETRY_DELAY), shorten(error));
    }

    private String shorten(String error) {
        return error.substring(0, Math.min(error.length(), 255));
    }
}
