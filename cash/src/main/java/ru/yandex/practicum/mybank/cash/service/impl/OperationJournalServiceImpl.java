package ru.yandex.practicum.mybank.cash.service.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.mybank.cash.mapper.RecordedMoneyOperationMapper;
import ru.yandex.practicum.mybank.cash.model.OperationStatus;
import ru.yandex.practicum.mybank.cash.model.RecordedMoneyOperation;
import ru.yandex.practicum.mybank.cash.repository.RecordedMoneyOperationRepository;
import ru.yandex.practicum.mybank.cash.service.OperationJournalService;
import ru.yandex.practicum.mybank.commons.event.NotificationEvent;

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
    public void register(RecordedMoneyOperation operation) {
        repository.saveAndFlush(operation);
    }

    @Override
    @Transactional(readOnly = true)
    public List<NotificationEvent> findBatch() {
        return repository.findDue(OperationStatus.APPLIED, Instant.now(), PageRequest.of(0, BATCH_SIZE))
                .stream().map(mapper::toEvent).toList();
    }

    @Override
    @Transactional
    public void markSent(UUID operationId) {
        repository.markSent(operationId, OperationStatus.SENT, Instant.now());
    }

    @Override
    @Transactional
    public void postpone(UUID operationId, String error) {
        String message = error.substring(0, Math.min(error.length(), 255));
        repository.postpone(operationId, Instant.now().plus(RETRY_DELAY), message);
    }
}
