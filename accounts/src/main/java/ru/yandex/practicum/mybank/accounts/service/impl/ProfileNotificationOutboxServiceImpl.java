package ru.yandex.practicum.mybank.accounts.service.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.mybank.accounts.mapper.ProfileNotificationMapper;
import ru.yandex.practicum.mybank.accounts.repository.ProfileNotificationRepository;
import ru.yandex.practicum.mybank.accounts.service.ProfileNotificationOutboxService;
import ru.yandex.practicum.mybank.commons.event.PendingNotification;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ProfileNotificationOutboxServiceImpl implements ProfileNotificationOutboxService {

    private static final int BATCH_SIZE = 20;
    private static final Duration RETRY_DELAY = Duration.ofSeconds(30);

    private final ProfileNotificationRepository notificationRepository;
    private final ProfileNotificationMapper notificationMapper;

    @Override
    @Transactional(readOnly = true)
    public List<PendingNotification> findBatch() {
        return notificationRepository.findDue(Instant.now(), PageRequest.of(0, BATCH_SIZE))
                .stream()
                .map(notificationMapper::toPendingNotification)
                .toList();
    }

    @Override
    @Transactional
    public void markSent(UUID notificationId) {
        notificationRepository.markSent(notificationId, Instant.now());
    }

    @Override
    @Transactional
    public void postpone(UUID notificationId, String error) {
        String message = error.substring(0, Math.min(error.length(), 1000));
        notificationRepository.postpone(notificationId, Instant.now().plus(RETRY_DELAY), message);
    }
}
