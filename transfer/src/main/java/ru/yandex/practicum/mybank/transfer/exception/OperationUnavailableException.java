package ru.yandex.practicum.mybank.transfer.exception;

import lombok.Getter;

@Getter
public class OperationUnavailableException extends RuntimeException {
    private final String reason;
    private final Integer upstreamStatus;

    public OperationUnavailableException(String reason) {
        this(reason, null);
    }

    public OperationUnavailableException(String reason, Integer upstreamStatus) {
        super("Money operation outcome could not be confirmed");
        this.reason = reason;
        this.upstreamStatus = upstreamStatus;
    }
}
