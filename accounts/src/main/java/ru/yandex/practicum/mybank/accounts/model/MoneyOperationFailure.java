package ru.yandex.practicum.mybank.accounts.model;

import ru.yandex.practicum.mybank.accounts.exception.AccountConflictException;
import ru.yandex.practicum.mybank.accounts.exception.AccountNotFoundException;
import ru.yandex.practicum.mybank.accounts.exception.InvalidAccountOperationException;

public enum MoneyOperationFailure {
    ACCOUNT_NOT_FOUND, INVALID_OPERATION, INSUFFICIENT_FUNDS;

    public static MoneyOperationFailure fromException(RuntimeException exception) {
        return switch (exception) {
            case AccountNotFoundException ignored -> ACCOUNT_NOT_FOUND;
            case InvalidAccountOperationException ignored -> INVALID_OPERATION;
            case AccountConflictException ignored -> INSUFFICIENT_FUNDS;
            default -> throw exception;
        };
    }

    public RuntimeException toException(String message) {
        return switch (this) {
            case ACCOUNT_NOT_FOUND -> new AccountNotFoundException();
            case INVALID_OPERATION -> new InvalidAccountOperationException(message);
            case INSUFFICIENT_FUNDS -> new AccountConflictException(message);
        };
    }
}
