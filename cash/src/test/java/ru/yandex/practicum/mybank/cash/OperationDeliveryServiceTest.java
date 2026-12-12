package ru.yandex.practicum.mybank.cash;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.ResourceAccessException;
import ru.yandex.practicum.mybank.cash.exception.OperationRejectedException;
import ru.yandex.practicum.mybank.cash.exception.OperationUnavailableException;
import ru.yandex.practicum.mybank.cash.model.OperationStatus;
import ru.yandex.practicum.mybank.cash.model.RecordedMoneyOperation;
import ru.yandex.practicum.mybank.cash.repository.RecordedMoneyOperationRepository;
import ru.yandex.practicum.mybank.cash.service.AccountsOperationClient;
import ru.yandex.practicum.mybank.cash.service.CashOperationService;
import ru.yandex.practicum.mybank.cash.service.OperationDeliveryService;
import ru.yandex.practicum.mybank.cash.service.OperationRecoveryJob;
import ru.yandex.practicum.mybank.commons.dto.CashAction;
import ru.yandex.practicum.mybank.commons.dto.CashOperationRequest;
import ru.yandex.practicum.mybank.commons.dto.MoneyOperationResponse;
import ru.yandex.practicum.mybank.commons.event.NotificationEvent;
import ru.yandex.practicum.mybank.commons.event.NotificationEventType;

import java.net.http.HttpTimeoutException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "spring.config.location=classpath:/application-test.yaml",
        "accounts.base-url=http://localhost:1",
        "spring.security.oauth2.client.registration.cash.provider=keycloak",
        "spring.security.oauth2.client.registration.cash.client-id=cash",
        "spring.security.oauth2.client.registration.cash.client-secret=batch-test-secret",
        "spring.security.oauth2.client.registration.cash.authorization-grant-type=client_credentials",
        "spring.security.oauth2.client.provider.keycloak.token-uri=http://localhost:1/token"
})
@Sql(statements = "DELETE FROM cash.money_operation")
class OperationDeliveryServiceTest {

    @Autowired
    private RecordedMoneyOperationRepository repository;
    @Autowired
    private OperationDeliveryService service;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private CashOperationService operations;
    @Autowired
    private OperationRecoveryJob recovery;
    @MockitoBean
    private AccountsOperationClient accounts;
    @MockitoBean
    private KafkaTemplate<String, NotificationEvent> template;
    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void sendsAtMostTwentyNotificationsInOneBatch() {
        List<RecordedMoneyOperation> notifications = new ArrayList<>();
        for (int index = 0; index < 21; index++) {
            notifications.add(notification("user-" + index, Instant.now().minusSeconds(1)));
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
        RecordedMoneyOperation failed = pendingNotification("ivanov", Instant.now().minusSeconds(2));
        RecordedMoneyOperation successful = pendingNotification("petrov", Instant.now().minusSeconds(1));
        when(template.sendDefault(eq(failed.getId().toString()), any(NotificationEvent.class)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));
        when(template.sendDefault(eq(successful.getId().toString()), any(NotificationEvent.class)))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

        Instant startedAt = Instant.now();
        service.deliverBatch();
        RecordedMoneyOperation postponed = reload(failed);
        assertThat(postponed.getSentAt()).isNull();
        assertThat(postponed.getErrorMessage()).contains("broker unavailable");
        assertThat(postponed.getNextAttemptAt()).isAfterOrEqualTo(startedAt.plusSeconds(30));
        assertThat(reload(successful).getSentAt()).isNotNull();

        service.deliverBatch();
        verify(template).sendDefault(eq(failed.getId().toString()), any(NotificationEvent.class));
        makeDue(failed);
        service.deliverBatch();
        assertThat(reload(failed).getSentAt()).isNotNull();
        assertThat(reload(failed).getErrorMessage()).isNull();
        verify(template, times(2)).sendDefault(
                eq(failed.getId().toString()),
                argThat(event -> event != null
                        && failed.getId().equals(event.eventId())
                        && event.eventType() == NotificationEventType.CASH_DEPOSITED
                        && "ivanov".equals(event.login())));
    }

    @Test
    void waitsForKafkaOutsideTransactionAndReleasesDatabaseLocksBeforeSending() throws Exception {
        RecordedMoneyOperation notification = pendingNotification("ivanov", Instant.now().minusSeconds(1));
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
                RecordedMoneyOperation processing = reload(notification);
                assertThat(processing.getSentAt()).isNull();
                // Запись доступна для UPDATE, пока Kafka ещё не подтвердила отправку.
                executor.submit(() -> jdbc.update("""
                        UPDATE cash.money_operation SET error_message = 'lock check' WHERE id = ?
                        """, notification.getId())).get(5, TimeUnit.SECONDS);
                verify(template).sendDefault(anyString(), any(NotificationEvent.class));
            } finally {
                confirmation.complete(mock(SendResult.class));
            }
            delivery.get(5, TimeUnit.SECONDS);
        }
        assertThat(reload(notification).getSentAt()).isNotNull();
        assertThat(reload(notification).getErrorMessage()).isNull();
    }

    @Test
    void recoversAnOperationAfterLosingTheAccountsResponse() {
        UUID id = UUID.randomUUID();
        CashOperationRequest request = new CashOperationRequest(id, CashAction.DEPOSIT, 10);
        MoneyOperationResponse confirmed = new MoneyOperationResponse(100L);
        when(accounts.execute(any(RecordedMoneyOperation.class))).thenAnswer(invocation -> {
            RecordedMoneyOperation operation = invocation.getArgument(0);
            assertThat(operation.getId()).isEqualTo(id);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(reload(operation).getStatus()).isEqualTo(OperationStatus.PENDING);
            throw new ResourceAccessException("Accounts response lost", new HttpTimeoutException("Response timed out"));
        }).thenAnswer(invocation -> {
            RecordedMoneyOperation operation = invocation.getArgument(0);
            assertThat(operation.getId()).isEqualTo(id);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return confirmed;
        });
        acknowledgeMessages();

        assertThatExceptionOfType(OperationUnavailableException.class)
                .isThrownBy(() -> operations.applyCashOperation("ivanov", request))
                .satisfies(exception -> {
                    assertThat(exception.getReason()).isEqualTo("ACCOUNTS_TIMEOUT");
                    assertThat(exception.getUpstreamStatus()).isNull();
                });
        service.deliverBatch();
        verifyNoInteractions(template);
        RecordedMoneyOperation pending = repository.findById(id).orElseThrow();
        assertThat(pending.getStatus()).isEqualTo(OperationStatus.PENDING);
        assertThat(pending.getNextAttemptAt()).isAfter(Instant.now());

        makeDue(pending);
        recovery.recoverBatch();

        assertThat(reload(pending).getStatus()).isEqualTo(OperationStatus.SENT);
        verify(template).sendDefault(id.toString(), new NotificationEvent(
                id, NotificationEventType.CASH_DEPOSITED, pending.getCreatedAt(), "ivanov"));
        assertThat(operations.applyCashOperation("ivanov", request)).isEqualTo(confirmed);
        CashOperationRequest changed = new CashOperationRequest(id, CashAction.DEPOSIT, 11);
        assertThatExceptionOfType(OperationRejectedException.class)
                .isThrownBy(() -> operations.applyCashOperation("ivanov", changed))
                .satisfies(exception -> assertThat(exception.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
        verify(accounts, times(2)).execute(any(RecordedMoneyOperation.class));
    }

    private RecordedMoneyOperation pendingNotification(String login, Instant createdAt) {
        return repository.saveAndFlush(notification(login, createdAt));
    }

    private RecordedMoneyOperation notification(String login, Instant createdAt) {
        RecordedMoneyOperation operation = new RecordedMoneyOperation(UUID.randomUUID(), login, null, NotificationEventType.CASH_DEPOSITED, 10);
        operation.setStatus(OperationStatus.APPLIED);
        operation.setCreatedAt(createdAt);
        operation.setNextAttemptAt(createdAt);
        operation.setBalance(100L);
        return operation;
    }

    private RecordedMoneyOperation reload(RecordedMoneyOperation notification) {
        return repository.findById(notification.getId()).orElseThrow();
    }

    private void makeDue(RecordedMoneyOperation notification) {
        jdbc.update("UPDATE cash.money_operation SET next_attempt_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(1)), notification.getId());
    }

    private void acknowledgeMessages() {
        when(template.sendDefault(anyString(), any(NotificationEvent.class)))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));
    }
}
