package ru.yandex.practicum.service.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import ru.yandex.practicum.exception.MoneyOperationRejectedException;
import ru.yandex.practicum.mybank.commons.dto.CashOperationRequest;
import ru.yandex.practicum.mybank.commons.dto.TransferRequest;
import ru.yandex.practicum.service.MoneyOperationsClient;


@Service
@RequiredArgsConstructor
public class MoneyOperationsClientImpl implements MoneyOperationsClient {

    private static final String UNCONFIRMED = "Не удалось подтвердить результат операции. Повторите отправку с теми же параметрами.";

    private final RestClient gateway;

    @Override
    public void applyCashOperation(CashOperationRequest operation) {
        post("/cash/operations", operation);
    }

    @Override
    public void transfer(TransferRequest transfer) {
        post("/transfer/operations", transfer);
    }

    private void post(String path, Object body) {
        try {
            gateway.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            String message = switch (status) {
                case 400 -> "Проверьте сумму и параметры операции";
                case 401, 403 -> "Войдите заново, чтобы выполнить операцию";
                case 404 -> "Счёт не найден";
                case 409 -> "Недостаточно средств";
                case 422 -> "Операция уже была отправлена с другими параметрами";
                default -> UNCONFIRMED;
            };
            boolean retryWithSameId = switch (status) {
                case 400, 404, 409, 422 -> false;
                default -> true;
            };
            throw new MoneyOperationRejectedException(message, exception, retryWithSameId);
        } catch (RestClientException exception) {
            throw new MoneyOperationRejectedException(UNCONFIRMED, exception, true);
        }
    }

}
