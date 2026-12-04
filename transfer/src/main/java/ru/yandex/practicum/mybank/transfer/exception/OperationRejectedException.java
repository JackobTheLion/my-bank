package ru.yandex.practicum.mybank.transfer.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public class OperationRejectedException extends RuntimeException {
    private final HttpStatus status;

    public OperationRejectedException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }
}
