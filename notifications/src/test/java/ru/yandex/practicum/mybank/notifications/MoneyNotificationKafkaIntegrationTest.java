package ru.yandex.practicum.mybank.notifications;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import ru.yandex.practicum.mybank.accounts.service.AccountService;
import ru.yandex.practicum.mybank.cash.exception.OperationRejectedException;
import ru.yandex.practicum.mybank.cash.exception.OperationUnavailableException;
import ru.yandex.practicum.mybank.cash.model.OperationStatus;
import ru.yandex.practicum.mybank.cash.repository.RecordedMoneyOperationRepository;
import ru.yandex.practicum.mybank.cash.service.CashOperationService;
import ru.yandex.practicum.mybank.cash.service.OperationDeliveryService;
import ru.yandex.practicum.mybank.cash.service.OperationRecoveryJob;
import ru.yandex.practicum.mybank.commons.dto.CashAction;
import ru.yandex.practicum.mybank.commons.dto.CashOperationRequest;
import ru.yandex.practicum.mybank.commons.dto.TransferRequest;
import ru.yandex.practicum.mybank.testsupport.*;
import ru.yandex.practicum.mybank.transfer.service.TransferService;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class MoneyNotificationKafkaIntegrationTest {

    @Container
    private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.2")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");

    @Test
    void cashAndTransferPublishEventsForSuccessfulOperations(CapturedOutput output) throws Exception {
        String topic = "money-events-" + UUID.randomUUID();
        try (Admin admin = admin(); TestTokenServer tokens = new TestTokenServer();
             ConfigurableApplicationContext accounts = NotificationIntegrationApplications.accounts(KAFKA, topic, MoneyJwtTestConfiguration.class)) {
            createTopic(admin, topic);
            try (ConfigurableApplicationContext notifications = NotificationIntegrationApplications.notifications(KAFKA, topic, "money-notifications");
                 ConfigurableApplicationContext cash = money("cash", topic, UUID.randomUUID().toString(), accounts, tokens);
                 ConfigurableApplicationContext transfer = money("transfer", topic, UUID.randomUUID().toString(), accounts, tokens)) {
                assertThat(notifications).isNotInstanceOf(WebServerApplicationContext.class);
                CashOperationService cashService = cash.getBean(CashOperationService.class);
                UUID deposit = UUID.randomUUID();
                assertThat(cashService.applyCashOperation("ivanov", new CashOperationRequest(deposit, CashAction.DEPOSIT, 25)).balance())
                        .isEqualTo(125L);
                recover(cash);
                UUID withdrawal = UUID.randomUUID();
                assertThat(cashService.applyCashOperation("ivanov", new CashOperationRequest(withdrawal, CashAction.WITHDRAW, 10)).balance())
                        .isEqualTo(115L);
                recover(cash);
                UUID sent = UUID.randomUUID();
                assertThat(transfer.getBean(TransferService.class).transfer("ivanov", new TransferRequest(sent, "petrov", 15)).balance())
                        .isEqualTo(100L);
                recover(transfer);
                assertThat(balance(accounts, "ivanov")).isEqualTo(100L);
                assertThat(balance(accounts, "petrov")).isEqualTo(265L);
                UUID rejected = UUID.randomUUID();
                assertThatThrownBy(() -> cashService.applyCashOperation(
                        "ivanov", new CashOperationRequest(rejected, CashAction.WITHDRAW, 101)))
                        .isInstanceOf(OperationRejectedException.class).hasMessage("Insufficient funds");
                assertThat(cash.getBean(RecordedMoneyOperationRepository.class).findById(rejected).orElseThrow().getStatus())
                        .isEqualTo(OperationStatus.REJECTED);
                recover(cash);
                await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                    assertThat(output).contains("type=CASH_DEPOSITED, eventId=" + deposit)
                            .contains("type=CASH_WITHDRAWN, eventId=" + withdrawal).contains("type=TRANSFER_SENT, eventId=" + sent);
                    assertThat(admin.listOffsets(Map.of(new TopicPartition(topic, 0), OffsetSpec.latest())).all()
                            .get(5, TimeUnit.SECONDS).get(new TopicPartition(topic, 0)).offset()).isEqualTo(3L);
                });
            }
        }
    }

    @Test
    void recoversTheNotificationAfterRestartWhenTheAccountsResponseWasLost() throws Exception {
        String topic = "money-response-lost-" + UUID.randomUUID();
        String database = UUID.randomUUID().toString();
        UUID id = UUID.randomUUID();
        CashOperationRequest request = new CashOperationRequest(id, CashAction.DEPOSIT, 20);
        try (Admin admin = admin(); TestTokenServer tokens = new TestTokenServer();
             ConfigurableApplicationContext accounts = NotificationIntegrationApplications.accounts(KAFKA, topic, MoneyJwtTestConfiguration.class)) {
            createTopic(admin, topic);
            try (ConfigurableApplicationContext cash = money("cash", topic, database, accounts, tokens, LostResponseTestConfiguration.class)) {
                cash.getBean(LostAccountsResponseClient.class).loseNextResponse();
                assertThatThrownBy(() -> cash.getBean(CashOperationService.class).applyCashOperation("ivanov", request))
                        .isInstanceOf(OperationUnavailableException.class);
                assertThat(balance(accounts, "ivanov")).isEqualTo(120L);
                assertThat(cash.getBean(RecordedMoneyOperationRepository.class).findById(id).orElseThrow().getStatus())
                        .isEqualTo(OperationStatus.PENDING);
                assertThat(admin.listOffsets(Map.of(new TopicPartition(topic, 0), OffsetSpec.latest())).all()
                        .get(5, TimeUnit.SECONDS).get(new TopicPartition(topic, 0)).offset()).isZero();
            }
            try (ConfigurableApplicationContext restartedCash = money("cash", topic, database, accounts, tokens)) {
                makeDue(restartedCash, id);
                recover(restartedCash);
                assertThat(restartedCash.getBean(CashOperationService.class).applyCashOperation("ivanov", request).balance())
                        .isEqualTo(120L);
                assertThat(balance(accounts, "ivanov")).isEqualTo(120L);
                assertThat(restartedCash.getBean(RecordedMoneyOperationRepository.class).findById(id).orElseThrow().getStatus())
                        .isEqualTo(OperationStatus.SENT);
                recover(restartedCash);
                assertThat(admin.listOffsets(Map.of(new TopicPartition(topic, 0), OffsetSpec.latest())).all()
                        .get(5, TimeUnit.SECONDS).get(new TopicPartition(topic, 0)).offset()).isEqualTo(1L);
            }
        }
    }

    @Test
    void retainsNotificationWhileKafkaIsUnavailable(CapturedOutput output) throws Exception {
        String topic = "money-kafka-unavailable-" + UUID.randomUUID();
        try (Admin admin = admin(); TestTokenServer tokens = new TestTokenServer();
             ConfigurableApplicationContext accounts = NotificationIntegrationApplications.accounts(KAFKA, topic, MoneyJwtTestConfiguration.class)) {
            createTopic(admin, topic);
            try (ConfigurableApplicationContext notifications = NotificationIntegrationApplications.notifications(KAFKA, topic, "outage-notifications");
                 ConfigurableApplicationContext cash = money("cash", topic, UUID.randomUUID().toString(), accounts, tokens)) {
                UUID id = UUID.randomUUID();
                cash.getBean(CashOperationService.class).applyCashOperation("ivanov", new CashOperationRequest(id, CashAction.DEPOSIT, 20));
                DockerClientFactory.instance().client().pauseContainerCmd(KAFKA.getContainerId()).exec();
                try {
                    cash.getBean(OperationDeliveryService.class).deliverBatch();
                    assertThat(cash.getBean(RecordedMoneyOperationRepository.class).findById(id).orElseThrow().getStatus())
                            .isEqualTo(OperationStatus.APPLIED);
                } finally {
                    DockerClientFactory.instance().client().unpauseContainerCmd(KAFKA.getContainerId()).exec();
                }
                makeDue(cash, id);
                recover(cash);
                assertThat(balance(accounts, "ivanov")).isEqualTo(120L);
                assertThat(cash.getBean(RecordedMoneyOperationRepository.class).findById(id).orElseThrow().getStatus())
                        .isEqualTo(OperationStatus.SENT);
                await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(output).contains("eventId=" + id));
            }
        }
    }

    private void makeDue(ConfigurableApplicationContext cash, UUID id) {
        cash.getBean(JdbcTemplate.class).update(
                "UPDATE cash.money_operation SET next_attempt_at = created_at WHERE id = ?", id);
    }

    private ConfigurableApplicationContext money(String service, String topic, String database,
                                                 ConfigurableApplicationContext accounts, TestTokenServer tokens, Class<?>... sources) {
        int port = Integer.parseInt(accounts.getEnvironment().getRequiredProperty("local.server.port"));
        return NotificationIntegrationApplications.money(service, KAFKA, topic, database, port, tokens.port(), sources);
    }

    private void recover(ConfigurableApplicationContext application) {
        if (isCash(application)) {
            application.getBean(OperationRecoveryJob.class).recoverBatch();
        } else {
            application.getBean(ru.yandex.practicum.mybank.transfer.service.OperationRecoveryJob.class).recoverBatch();
        }
    }

    private boolean isCash(ConfigurableApplicationContext application) {
        return "cash".equals(application.getEnvironment().getProperty("spring.application.name"));
    }

    private long balance(ConfigurableApplicationContext accounts, String login) {
        return accounts.getBean(AccountService.class).getByLogin(login).balance();
    }

    private Admin admin() {
        return Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()));
    }

    private void createTopic(Admin admin, String topic) throws Exception {
        admin.createTopics(List.of(new NewTopic(topic, 1, (short) 1))).all().get(10, TimeUnit.SECONDS);
    }
}
