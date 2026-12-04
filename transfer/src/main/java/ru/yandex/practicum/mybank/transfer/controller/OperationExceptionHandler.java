package ru.yandex.practicum.mybank.transfer.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import ru.yandex.practicum.mybank.transfer.exception.OperationRejectedException;
import ru.yandex.practicum.mybank.transfer.exception.OperationUnavailableException;

@RestControllerAdvice
public class OperationExceptionHandler {
    @ExceptionHandler(OperationRejectedException.class)
    public ProblemDetail rejected(OperationRejectedException exception) {
        return ProblemDetail.forStatusAndDetail(exception.getStatus(), exception.getMessage());
    }

    @ExceptionHandler(OperationUnavailableException.class)
    public ProblemDetail unavailable(OperationUnavailableException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage());
    }

}
