package ru.yandex.practicum.mybank.transfer.exception;

public class OperationUnavailableException extends RuntimeException {
    public OperationUnavailableException() {
        super("Money operation outcome could not be confirmed");
    }
}
