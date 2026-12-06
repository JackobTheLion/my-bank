package ru.yandex.practicum.mybank.accounts.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.MappingConstants;
import ru.yandex.practicum.mybank.accounts.model.MoneyOperationResult;
import ru.yandex.practicum.mybank.commons.dto.MoneyOperationResponse;

@Mapper(componentModel = MappingConstants.ComponentModel.SPRING)
public interface MoneyOperationResultMapper {

    MoneyOperationResponse toResponse(MoneyOperationResult result);
}
