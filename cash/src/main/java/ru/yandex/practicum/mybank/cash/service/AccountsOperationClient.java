package ru.yandex.practicum.mybank.cash.service;

import ru.yandex.practicum.mybank.cash.model.RecordedMoneyOperation;
import ru.yandex.practicum.mybank.commons.dto.MoneyOperationResponse;

public interface AccountsOperationClient {
    MoneyOperationResponse execute(RecordedMoneyOperation operation);
}
