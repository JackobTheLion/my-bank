package ru.yandex.practicum.mybank.commons.event;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.UUID;

public record NotificationEvent(
        @NotNull UUID eventId,
        @NotNull NotificationEventType eventType,
        @NotNull @JsonFormat(shape = JsonFormat.Shape.STRING) Instant occurredAt,
        @NotBlank String login
) {
}
