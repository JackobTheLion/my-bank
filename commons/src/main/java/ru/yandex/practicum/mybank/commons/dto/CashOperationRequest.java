package ru.yandex.practicum.mybank.commons.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.util.UUID;

public record CashOperationRequest(
        @NotNull UUID operationId,
        @NotNull CashAction action,
        @Positive long amount
) {
}
