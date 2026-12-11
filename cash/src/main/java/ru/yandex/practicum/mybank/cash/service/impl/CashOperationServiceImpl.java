package ru.yandex.practicum.mybank.cash.service.impl;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import ru.yandex.practicum.mybank.cash.exception.OperationRejectedException;
import ru.yandex.practicum.mybank.cash.exception.OperationUnavailableException;
import ru.yandex.practicum.mybank.cash.model.RecordedMoneyOperation;
import ru.yandex.practicum.mybank.cash.service.AccountsOperationClient;
import ru.yandex.practicum.mybank.cash.service.CashOperationService;
import ru.yandex.practicum.mybank.cash.service.OperationJournalService;
import ru.yandex.practicum.mybank.commons.dto.CashAction;
import ru.yandex.practicum.mybank.commons.dto.CashOperationRequest;
import ru.yandex.practicum.mybank.commons.dto.MoneyOperationResponse;
import ru.yandex.practicum.mybank.commons.event.NotificationEventType;
import ru.yandex.practicum.mybank.commons.tracing.DeferredTracing;

@Service
@RequiredArgsConstructor
public class CashOperationServiceImpl implements CashOperationService {
    private final AccountsOperationClient accounts;
    private final OperationJournalService journal;
    private final DeferredTracing tracing;
    private final MeterRegistry metrics;

    @Override
    public MoneyOperationResponse applyCashOperation(String login, CashOperationRequest request) {
        NotificationEventType eventType = request.action() == CashAction.DEPOSIT ? NotificationEventType.CASH_DEPOSITED : NotificationEventType.CASH_WITHDRAWN;
        RecordedMoneyOperation operation = new RecordedMoneyOperation(request.operationId(), login, null, eventType, request.amount());
        operation.setTraceparent(tracing.currentTraceparent());
        return process(journal.findOrRegister(operation));
    }

    @Override
    public void recoverPending() {
        for (RecordedMoneyOperation operation : journal.findPending()) {
            try {
                tracing.run("money-operation.recover", operation.getTraceparent(), () -> applyPending(operation));
            } catch (OperationRejectedException | OperationUnavailableException exception) {
                // Журнал уже хранит отказ или время следующей попытки.
            }
        }
    }

    private MoneyOperationResponse process(RecordedMoneyOperation operation) {
        return switch (operation.getStatus()) {
            case PENDING -> applyPending(operation);
            case APPLIED, SENT -> new MoneyOperationResponse(operation.getBalance());
            case REJECTED -> throw new OperationRejectedException(
                    HttpStatus.valueOf(operation.getErrorStatus()), operation.getErrorMessage());
        };
    }

    private MoneyOperationResponse applyPending(RecordedMoneyOperation operation) {
        MoneyOperationResponse response;
        try {
            response = execute(operation);
        } catch (OperationRejectedException exception) {
            boolean rejected = journal.markRejected(operation.getId(), exception.getStatus().value(), exception.getMessage());
            if (rejected && operation.getEventType() == NotificationEventType.CASH_WITHDRAWN) {
                metrics.counter("bank.cash.withdrawal.failures", "login", operation.getLogin()).increment();
            }
            throw exception;
        } catch (OperationUnavailableException exception) {
            journal.postponePending(operation.getId());
            throw exception;
        }
        journal.markApplied(operation.getId(), response.balance());
        return response;
    }

    private MoneyOperationResponse execute(RecordedMoneyOperation operation) {
        try {
            MoneyOperationResponse response = accounts.execute(operation);
            if (response == null || response.balance() == null) {
                throw new OperationUnavailableException();
            }
            return response;
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            if (status == 400 || status == 404 || status == 409 || status == 422) {
                throw new OperationRejectedException(HttpStatus.valueOf(status), detail(exception));
            }
            throw new OperationUnavailableException();
        } catch (RestClientException | OAuth2AuthorizationException exception) {
            throw new OperationUnavailableException();
        }
    }

    private String detail(RestClientResponseException exception) {
        try {
            ProblemDetail problem = exception.getResponseBodyAs(ProblemDetail.class);
            if (problem != null && problem.getDetail() != null) {
                return problem.getDetail();
            }
        } catch (RuntimeException unreadableBody) {
            // В ответах без ProblemDetail сохраняем описание статуса.
        }
        return switch (HttpStatus.valueOf(exception.getStatusCode().value())) {
            case BAD_REQUEST -> "Invalid money operation";
            case NOT_FOUND -> "Account not found";
            case CONFLICT -> "Insufficient funds";
            case UNPROCESSABLE_ENTITY -> "Operation ID is already used with different parameters";
            default -> throw new IllegalStateException("Unexpected rejection status");
        };
    }
}
