package ru.yandex.practicum.mybank.commons.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record AccountsTransferRequest(
        @NotNull UUID operationId,
        @NotBlank @Size(max = 255) String senderLogin,
        @NotBlank @Size(max = 255) String recipientLogin,
        @Positive long amount
) {
}
