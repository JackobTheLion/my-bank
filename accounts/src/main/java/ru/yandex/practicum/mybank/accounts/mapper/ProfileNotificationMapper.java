package ru.yandex.practicum.mybank.accounts.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import ru.yandex.practicum.mybank.accounts.model.ProfileNotification;
import ru.yandex.practicum.mybank.commons.event.NotificationEvent;

@Mapper(componentModel = MappingConstants.ComponentModel.SPRING)
public interface ProfileNotificationMapper {

    @Mapping(target = "eventId", source = "id")
    @Mapping(target = "eventType", constant = "PROFILE_UPDATED")
    @Mapping(target = "occurredAt", source = "createdAt")
    NotificationEvent toEvent(ProfileNotification notification);
}
