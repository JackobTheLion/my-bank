package ru.yandex.practicum.mybank.cash.service.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import ru.yandex.practicum.mybank.cash.exception.OperationUnavailableException;
import ru.yandex.practicum.mybank.cash.mapper.RecordedMoneyOperationMapper;
import ru.yandex.practicum.mybank.cash.model.RecordedMoneyOperation;
import ru.yandex.practicum.mybank.cash.service.AccountsOperationClient;
import ru.yandex.practicum.mybank.commons.dto.MoneyOperationResponse;

@Component
@RequiredArgsConstructor
public class CashAccountsOperationClient implements AccountsOperationClient {
    private final RestClient cashClient;
    private final RecordedMoneyOperationMapper mapper;

    @Override
    public MoneyOperationResponse execute(RecordedMoneyOperation operation) {
        ResponseEntity<MoneyOperationResponse> response = cashClient.post().uri("/internal/accounts/cash-operations")
                .body(mapper.toCashRequest(operation))
                .retrieve()
                .toEntity(MoneyOperationResponse.class);
        MoneyOperationResponse body = response.getBody();
        if (body == null || body.balance() == null) {
            throw new OperationUnavailableException("ACCOUNTS_EMPTY_RESPONSE", response.getStatusCode().value());
        }
        return body;
    }
}
