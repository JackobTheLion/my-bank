package ru.yandex.practicum.mybank.accounts.model;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Entity
@Table(name = "money_operation_result")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MoneyOperationResult {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String login;

    private String recipientLogin;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private MoneyOperationType operationType;

    @Column(nullable = false)
    private long amount;

    private Long balance;

    @Enumerated(EnumType.STRING)
    private MoneyOperationFailure failure;

    private String errorMessage;

    public void complete(long balance) {
        this.balance = balance;
    }

    public void reject(RuntimeException exception) {
        failure = MoneyOperationFailure.fromException(exception);
        errorMessage = exception.getMessage();
    }
}
