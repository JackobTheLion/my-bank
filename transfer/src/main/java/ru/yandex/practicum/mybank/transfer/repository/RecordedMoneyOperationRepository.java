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
            where o.id = :id and o.sentAt is null
            """)
    void markSent(UUID id, OperationStatus status, Instant sentAt);

    @Modifying
    @Query("""
            update RecordedMoneyOperation o
            set o.nextAttemptAt = :nextAttemptAt, o.errorMessage = :error
            where o.id = :id and o.sentAt is null
            """)
    void postpone(UUID id, Instant nextAttemptAt, String error);
}
