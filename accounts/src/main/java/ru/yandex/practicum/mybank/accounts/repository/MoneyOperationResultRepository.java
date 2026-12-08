package ru.yandex.practicum.mybank.accounts.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import ru.yandex.practicum.mybank.accounts.model.MoneyOperationResult;

import java.util.UUID;

public interface MoneyOperationResultRepository extends JpaRepository<MoneyOperationResult, UUID> {

    @Modifying
    @Query(value = """
            insert into {h-schema}money_operation_result (id, login, recipient_login, operation_type, amount)
            values (:id, :login, :recipientLogin, :operationType, :amount)
            on conflict do nothing
            """, nativeQuery = true)
    int insertIfAbsent(UUID id, String login, String recipientLogin, String operationType, long amount);
}
