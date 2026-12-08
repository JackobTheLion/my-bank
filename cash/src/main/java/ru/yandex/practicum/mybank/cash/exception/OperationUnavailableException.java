package ru.yandex.practicum.mybank.cash.exception;

public class OperationUnavailableException extends RuntimeException {
    public OperationUnavailableException() {
        super("Money operation outcome could not be confirmed");
    }
}
