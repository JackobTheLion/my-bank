package ru.yandex.practicum.exception;

import lombok.Getter;

@Getter
public class MoneyOperationRejectedException extends RuntimeException {
    private final boolean retryWithSameId;

    public MoneyOperationRejectedException(String message, Throwable cause, boolean retryWithSameId) {
        super(message, cause);
        this.retryWithSameId = retryWithSameId;
    }
}
