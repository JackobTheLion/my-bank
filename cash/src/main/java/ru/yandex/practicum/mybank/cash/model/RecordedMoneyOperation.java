package ru.yandex.practicum.mybank.cash.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import ru.yandex.practicum.mybank.commons.event.NotificationEventType;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "money_operation")
@Getter
@Setter
@NoArgsConstructor
public class RecordedMoneyOperation {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String login;

    private String recipientLogin;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private NotificationEventType eventType;

    @Column(nullable = false)
    private long amount;

    @Column(nullable = false)
    private Instant createdAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OperationStatus status;

    private Long balance;

    private Integer errorStatus;

    private String errorMessage;

    private Instant sentAt;

    @Column(length = 55)
    private String traceparent;

    @Column(nullable = false)
    private Instant nextAttemptAt;

    public RecordedMoneyOperation(UUID id, String login, String recipientLogin, NotificationEventType eventType, long amount) {
        this.id = id;
        this.login = login;
        this.recipientLogin = recipientLogin;
        this.eventType = eventType;
        this.amount = amount;
        createdAt = Instant.now();
        nextAttemptAt = createdAt;
        status = OperationStatus.PENDING;
    }

    public boolean matches(RecordedMoneyOperation operation) {
        return login.equals(operation.login)
                && Objects.equals(recipientLogin, operation.recipientLogin)
                && eventType == operation.eventType
                && amount == operation.amount;
    }
}
