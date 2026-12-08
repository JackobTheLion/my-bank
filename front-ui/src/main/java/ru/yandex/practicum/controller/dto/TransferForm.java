package ru.yandex.practicum.controller.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record TransferForm(
        @NotNull(message = "Отправьте форму ещё раз") UUID operationId,
        @NotBlank(message = "Выберите получателя") @Size(max = 255) String recipientLogin,
        @NotNull(message = "Укажите сумму") @Positive(message = "Сумма должна быть больше нуля") Long amount
) {
}
