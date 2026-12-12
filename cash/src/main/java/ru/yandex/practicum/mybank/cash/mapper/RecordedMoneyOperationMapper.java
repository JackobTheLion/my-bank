package ru.yandex.practicum.mybank.cash.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import ru.yandex.practicum.mybank.cash.model.RecordedMoneyOperation;
import ru.yandex.practicum.mybank.commons.dto.AccountsCashOperationRequest;
import ru.yandex.practicum.mybank.commons.dto.CashAction;
import ru.yandex.practicum.mybank.commons.event.NotificationEvent;
import ru.yandex.practicum.mybank.commons.event.NotificationEventType;
import ru.yandex.practicum.mybank.commons.event.PendingNotification;

@Mapper(componentModel = MappingConstants.ComponentModel.SPRING)
public interface RecordedMoneyOperationMapper {

    @Mapping(target = "eventId", source = "id")
    @Mapping(target = "occurredAt", source = "createdAt")
    NotificationEvent toEvent(RecordedMoneyOperation operation);

    @Mapping(target = "event", source = "operation")
    PendingNotification toPendingNotification(RecordedMoneyOperation operation);

    @Mapping(target = "action", source = "eventType")
    @Mapping(target = "operationId", source = "id")
    AccountsCashOperationRequest toCashRequest(RecordedMoneyOperation operation);

    default CashAction toCashAction(NotificationEventType eventType) {
        return switch (eventType) {
            case CASH_DEPOSITED -> CashAction.DEPOSIT;
            case CASH_WITHDRAWN -> CashAction.WITHDRAW;
            default -> throw new IllegalArgumentException("Not a cash operation");
        };
    }
}
