package ru.yandex.practicum.mybank.transfer.repository;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import ru.yandex.practicum.mybank.transfer.model.OperationStatus;
import ru.yandex.practicum.mybank.transfer.model.RecordedMoneyOperation;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface RecordedMoneyOperationRepository extends JpaRepository<RecordedMoneyOperation, UUID> {

    @Modifying
    @Query(value = """
            insert into {h-schema}money_operation (id, login, recipient_login, event_type, amount, created_at, status, next_attempt_at, traceparent)
            values (:id, :login, :recipientLogin, :eventType, :amount, :createdAt, 'PENDING', :createdAt, :traceparent)
            on conflict do nothing
            """, nativeQuery = true)
    void insertPendingIfAbsent(UUID id, String login, String recipientLogin, String eventType, long amount,
                               Instant createdAt, String traceparent);

    @Modifying
    @Query("""
            update RecordedMoneyOperation o
            set o.status = APPLIED, o.balance = :balance, o.nextAttemptAt = :nextAttemptAt
            where o.id = :id and o.status = PENDING
            """)
    void markApplied(UUID id, long balance, Instant nextAttemptAt);

    @Modifying
    @Query("""
            update RecordedMoneyOperation o
            set o.status = REJECTED, o.errorStatus = :errorStatus, o.errorMessage = :errorMessage
            where o.id = :id and o.status = PENDING
            """)
    void markRejected(UUID id, int errorStatus, String errorMessage);

    @Modifying
    @Query("""
            update RecordedMoneyOperation o
            set o.nextAttemptAt = :nextAttemptAt
            where o.id = :id and o.status = PENDING
            """)
    void postponePending(UUID id, Instant nextAttemptAt);

    @Query("""
            select o from RecordedMoneyOperation o
            where o.status = :status and o.nextAttemptAt <= :now
            order by o.nextAttemptAt, o.createdAt, o.id
            """)
    List<RecordedMoneyOperation> findDue(OperationStatus status, Instant now, Pageable pageable);

    @Modifying
    @Query("""
            update RecordedMoneyOperation o
            set o.status = :status, o.sentAt = :sentAt, o.errorMessage = null
            where o.id = :id and o.status = APPLIED
            """)
    void markSent(UUID id, OperationStatus status, Instant sentAt);

    @Modifying
    @Query("""
            update RecordedMoneyOperation o
            set o.nextAttemptAt = :nextAttemptAt, o.errorMessage = :error
            where o.id = :id and o.status = APPLIED
            """)
    void postpone(UUID id, Instant nextAttemptAt, String error);
}
