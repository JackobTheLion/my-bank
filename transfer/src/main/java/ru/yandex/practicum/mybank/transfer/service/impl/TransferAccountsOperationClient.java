package ru.yandex.practicum.mybank.transfer.service.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import ru.yandex.practicum.mybank.commons.dto.MoneyOperationResponse;
import ru.yandex.practicum.mybank.transfer.mapper.RecordedMoneyOperationMapper;
import ru.yandex.practicum.mybank.transfer.model.RecordedMoneyOperation;
import ru.yandex.practicum.mybank.transfer.service.AccountsOperationClient;

@Component
@RequiredArgsConstructor
public class TransferAccountsOperationClient implements AccountsOperationClient {
    private final RestClient transferClient;
    private final RecordedMoneyOperationMapper mapper;

    @Override
    public MoneyOperationResponse execute(RecordedMoneyOperation operation) {
        return transferClient.post().uri("/internal/accounts/transfers")
                .body(mapper.toTransferRequest(operation))
                .retrieve()
                .body(MoneyOperationResponse.class);
    }
}
