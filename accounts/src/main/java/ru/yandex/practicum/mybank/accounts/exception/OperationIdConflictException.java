package ru.yandex.practicum.mybank.accounts.exception;

public class OperationIdConflictException extends RuntimeException {

    public OperationIdConflictException() {
        super("Operation ID is already used with different parameters");
    }
}
