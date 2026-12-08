package ru.yandex.practicum.mybank.testsupport;

import lombok.RequiredArgsConstructor;
import org.springframework.web.client.ResourceAccessException;
import ru.yandex.practicum.mybank.cash.model.RecordedMoneyOperation;
import ru.yandex.practicum.mybank.cash.service.AccountsOperationClient;
import ru.yandex.practicum.mybank.commons.dto.MoneyOperationResponse;

import java.util.concurrent.atomic.AtomicBoolean;

@RequiredArgsConstructor
public class LostAccountsResponseClient implements AccountsOperationClient {
    private final AccountsOperationClient delegate;
    private final AtomicBoolean loseResponse = new AtomicBoolean();

    public void loseNextResponse() {
        loseResponse.set(true);
    }

    @Override
    public MoneyOperationResponse execute(RecordedMoneyOperation operation) {
        MoneyOperationResponse result = delegate.execute(operation);
        if (loseResponse.getAndSet(false)) {
            throw new ResourceAccessException("Accounts response lost after commit");
        }
        return result;
    }
}
