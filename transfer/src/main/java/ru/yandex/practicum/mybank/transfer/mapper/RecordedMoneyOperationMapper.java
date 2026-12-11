package ru.yandex.practicum.mybank.transfer.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import ru.yandex.practicum.mybank.commons.dto.AccountsTransferRequest;
import ru.yandex.practicum.mybank.commons.event.NotificationEvent;
import ru.yandex.practicum.mybank.commons.event.PendingNotification;
import ru.yandex.practicum.mybank.transfer.model.RecordedMoneyOperation;

@Mapper(componentModel = MappingConstants.ComponentModel.SPRING)
public interface RecordedMoneyOperationMapper {

    @Mapping(target = "eventId", source = "id")
    @Mapping(target = "occurredAt", source = "createdAt")
    NotificationEvent toEvent(RecordedMoneyOperation operation);

    @Mapping(target = "event", source = "operation")
    PendingNotification toPendingNotification(RecordedMoneyOperation operation);

    @Mapping(target = "senderLogin", source = "login")
    @Mapping(target = "operationId", source = "id")
    AccountsTransferRequest toTransferRequest(RecordedMoneyOperation operation);

}
