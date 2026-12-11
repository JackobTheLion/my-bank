package ru.yandex.practicum.mybank.accounts;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ru.yandex.practicum.mybank.accounts.model.ProfileNotification;
import ru.yandex.practicum.mybank.accounts.repository.ProfileNotificationRepository;
import ru.yandex.practicum.mybank.accounts.service.ProfileNotificationService;
import ru.yandex.practicum.mybank.commons.event.NotificationEvent;
import ru.yandex.practicum.mybank.commons.event.NotificationEventType;
import ru.yandex.practicum.mybank.commons.tracing.DeferredTracing;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "spring.config.location=classpath:/application-test.yaml",
        "accounts.database.schema=accounts_delivery_test",
        "management.tracing.propagation.type=w3c",
        "management.tracing.sampling.probability=1",
        "management.zipkin.tracing.export.enabled=false"
})
@AutoConfigureObservability
@Sql(statements = "DELETE FROM accounts_delivery_test.profile_notification")
class ProfileNotificationServiceTest {

    @Autowired
    private ProfileNotificationRepository repository;
    @Autowired
    private ProfileNotificationService service;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Tracer tracer;
    @Autowired
    private DeferredTracing tracing;
    @MockitoBean
    private KafkaTemplate<String, NotificationEvent> template;
    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void sendsAtMostTwentyNotificationsInOneBatch() {
        List<ProfileNotification> notifications = new ArrayList<>();
        for (int index = 0; index < 21; index++) {
            notifications.add(new ProfileNotification("user-" + index, Instant.now().minusSeconds(1)));
        }
        repository.saveAllAndFlush(notifications);
        acknowledgeMessages();

        service.deliverBatch();
        assertThat(repository.findAll().stream().filter(notification -> notification.getSentAt() != null).count())
                .isEqualTo(20);
        service.deliverBatch();
        assertThat(repository.findAll()).allSatisfy(notification -> assertThat(notification.getSentAt()).isNotNull());
        verify(template, times(21)).sendDefault(anyString(), any(NotificationEvent.class));
    }

    @Test
    void postponesFailedRecordAndContinuesWithOtherNotifications() {
        Span firstRequest = tracer.spanBuilder().name("first-request").start();
        Span secondRequest = tracer.spanBuilder().name("second-request").start();
        ProfileNotification failed = tracedNotification("ivanov", Instant.now().minusSeconds(2), firstRequest);
        ProfileNotification successful = tracedNotification("petrov", Instant.now().minusSeconds(1), secondRequest);
        List<String> attemptSpanIds = new ArrayList<>();
        when(template.sendDefault(eq(failed.getId().toString()), any(NotificationEvent.class)))
                .thenAnswer(invocation -> {
                    attemptSpanIds.add(assertDeliveryTrace(firstRequest));
                    return CompletableFuture.failedFuture(new IllegalStateException("broker unavailable"));
                }).thenAnswer(invocation -> {
                    attemptSpanIds.add(assertDeliveryTrace(firstRequest));
                    return CompletableFuture.completedFuture(mock(SendResult.class));
                });
        when(template.sendDefault(eq(successful.getId().toString()), any(NotificationEvent.class)))
                .thenAnswer(invocation -> {
                    assertDeliveryTrace(secondRequest);
                    return CompletableFuture.completedFuture(mock(SendResult.class));
                });

        Instant startedAt = Instant.now();
        service.deliverBatch();
        ProfileNotification postponed = reload(failed);
        assertThat(postponed.getSentAt()).isNull();
        assertThat(postponed.getLastError()).contains("broker unavailable");
        assertThat(postponed.getNextAttemptAt()).isAfterOrEqualTo(startedAt.plusSeconds(30));
        assertThat(reload(successful).getSentAt()).isNotNull();

        service.deliverBatch();
        verify(template).sendDefault(eq(failed.getId().toString()), any(NotificationEvent.class));
        makeDue(failed);
        service.deliverBatch();
        assertThat(reload(failed).getSentAt()).isNotNull();
        assertThat(reload(failed).getLastError()).isNull();
        assertThat(attemptSpanIds).hasSize(2).doesNotHaveDuplicates();
        assertThat(tracer.currentSpan()).isNull();
        verify(template, times(2)).sendDefault(
                eq(failed.getId().toString()),
                argThat(event -> event != null
                        && failed.getId().equals(event.eventId())
                        && event.eventType() == NotificationEventType.PROFILE_UPDATED
                        && "ivanov".equals(event.login())));
    }

    @Test
    void waitsForKafkaOutsideTransactionAndReleasesDatabaseLocksBeforeSending() throws Exception {
        ProfileNotification notification = pendingNotification("ivanov", Instant.now().minusSeconds(1));
        CompletableFuture<SendResult<String, NotificationEvent>> confirmation = new CompletableFuture<>();
        CountDownLatch submitted = new CountDownLatch(1);
        when(template.sendDefault(anyString(), any(NotificationEvent.class))).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            submitted.countDown();
            return confirmation;
        });

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> delivery = executor.submit(service::deliverBatch);
            try {
                assertThat(submitted.await(5, TimeUnit.SECONDS)).isTrue();
                ProfileNotification processing = reload(notification);
                assertThat(processing.getSentAt()).isNull();
                // Запись доступна для UPDATE, пока Kafka ещё не подтвердила отправку.
                executor.submit(() -> jdbc.update("""
                        UPDATE accounts_delivery_test.profile_notification SET last_error = 'lock check' WHERE id = ?
                        """, notification.getId())).get(5, TimeUnit.SECONDS);
                verify(template).sendDefault(anyString(), any(NotificationEvent.class));
            } finally {
                confirmation.complete(mock(SendResult.class));
            }
            delivery.get(5, TimeUnit.SECONDS);
        }
        assertThat(reload(notification).getSentAt()).isNotNull();
        assertThat(reload(notification).getLastError()).isNull();
    }

    private ProfileNotification pendingNotification(String login, Instant createdAt) {
        return repository.saveAndFlush(new ProfileNotification(login, createdAt));
    }

    private ProfileNotification tracedNotification(String login, Instant createdAt, Span request) {
        try (Tracer.SpanInScope ignored = tracer.withSpan(request)) {
            ProfileNotification notification = new ProfileNotification(login, createdAt);
            notification.setTraceparent(tracing.currentTraceparent());
            return repository.saveAndFlush(notification);
        } finally {
            request.end();
        }
    }

    private String assertDeliveryTrace(Span request) {
        TraceContext delivery = tracer.currentSpan().context();
        assertThat(delivery.traceId()).isEqualTo(request.context().traceId());
        assertThat(delivery.parentId()).isEqualTo(request.context().spanId());
        return delivery.spanId();
    }

    private ProfileNotification reload(ProfileNotification notification) {
        return repository.findById(notification.getId()).orElseThrow();
    }

    private void makeDue(ProfileNotification notification) {
        jdbc.update("UPDATE accounts_delivery_test.profile_notification SET next_attempt_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(1)), notification.getId());
    }

    private void acknowledgeMessages() {
        when(template.sendDefault(anyString(), any(NotificationEvent.class)))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));
    }
}
