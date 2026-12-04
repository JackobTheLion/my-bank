package ru.yandex.practicum.mybank.accounts.repository;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import ru.yandex.practicum.mybank.accounts.model.ProfileNotification;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ProfileNotificationRepository extends JpaRepository<ProfileNotification, UUID> {

    @Query("""
            select n from ProfileNotification n
            where n.sentAt is null and n.nextAttemptAt <= :now
            order by n.nextAttemptAt, n.createdAt, n.id
            """)
    List<ProfileNotification> findDue(Instant now, Pageable pageable);

    @Modifying
    @Query("""
            update ProfileNotification n
            set n.sentAt = :sentAt, n.lastError = null
            where n.id = :id and n.sentAt is null
            """)
    void markSent(UUID id, Instant sentAt);

    @Modifying
    @Query("""
            update ProfileNotification n
            set n.nextAttemptAt = :nextAttemptAt, n.lastError = :error
            where n.id = :id and n.sentAt is null
            """)
    void postpone(UUID id, Instant nextAttemptAt, String error);
}
