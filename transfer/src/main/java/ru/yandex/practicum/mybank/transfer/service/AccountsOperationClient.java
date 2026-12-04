package ru.yandex.practicum.mybank.transfer.service;

import ru.yandex.practicum.mybank.commons.dto.MoneyOperationResponse;
import ru.yandex.practicum.mybank.transfer.model.RecordedMoneyOperation;

public interface AccountsOperationClient {
    MoneyOperationResponse execute(RecordedMoneyOperation operation);
}
