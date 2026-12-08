package ru.yandex.practicum.mybank.accounts;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import ru.yandex.practicum.mybank.accounts.exception.AccountConflictException;
import ru.yandex.practicum.mybank.accounts.exception.OperationIdConflictException;
import ru.yandex.practicum.mybank.accounts.service.MoneyOperationService;
import ru.yandex.practicum.mybank.commons.dto.AccountsCashOperationRequest;
import ru.yandex.practicum.mybank.commons.dto.AccountsTransferRequest;
import ru.yandex.practicum.mybank.commons.dto.CashAction;
import ru.yandex.practicum.mybank.commons.dto.MoneyOperationResponse;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.config.location=classpath:/application-test.yaml",
        "accounts.database.schema=accounts_test",
        "management.endpoint.health.probes.enabled=true"
})
@AutoConfigureMockMvc
@Sql(statements = {
        "DELETE FROM accounts_test.profile_notification",
        "DELETE FROM accounts_test.money_operation_result",
        "DELETE FROM accounts_test.account",
        """
                INSERT INTO accounts_test.account (login, name, birth_date, balance)
                VALUES ('ivanov', 'Иванов Иван', DATE '2001-01-01', 100),
                       ('petrov', 'Петров Пётр', DATE '1998-05-12', 250);
                """
})
class CurrentAccountIntegrationTest {

    @Test
    void returnsOriginalCashResultAfterAnotherOperationChangesTheBalance() {
        AccountsCashOperationRequest request = new AccountsCashOperationRequest(UUID.randomUUID(), "ivanov", CashAction.DEPOSIT, 20);
        AccountsCashOperationRequest other = new AccountsCashOperationRequest(UUID.randomUUID(), "ivanov", CashAction.DEPOSIT, 20);

        assertThat(moneyOperationService.applyCashOperation(request).balance()).isEqualTo(120L);
        assertThat(moneyOperationService.applyCashOperation(other).balance()).isEqualTo(140L);
        assertThat(moneyOperationService.applyCashOperation(request).balance()).isEqualTo(120L);
        assertThat(balance("ivanov")).isEqualTo(140L);
    }

    @Test
    void repeatsTheOriginalRejectionEvenAfterTheAccountHasEnoughFunds() {
        UUID id = UUID.randomUUID();
        AccountsCashOperationRequest withdrawal = new AccountsCashOperationRequest(id, "ivanov", CashAction.WITHDRAW, 120);
        AccountsCashOperationRequest deposit = new AccountsCashOperationRequest(UUID.randomUUID(), "ivanov", CashAction.DEPOSIT, 50);

        assertThatThrownBy(() -> moneyOperationService.applyCashOperation(withdrawal))
                .isInstanceOf(AccountConflictException.class).hasMessage("Insufficient funds");
        moneyOperationService.applyCashOperation(deposit);
        assertThatThrownBy(() -> moneyOperationService.applyCashOperation(withdrawal))
                .isInstanceOf(AccountConflictException.class).hasMessage("Insufficient funds");
        assertThatThrownBy(() -> moneyOperationService.transfer(new AccountsTransferRequest(id, "ivanov", "petrov", 120)))
                .isInstanceOf(OperationIdConflictException.class);
        assertThat(balance("ivanov")).isEqualTo(150L);
        assertThat(balance("petrov")).isEqualTo(250L);
    }

    @Test
    void exposesHealthWithoutAuthentication() throws Exception {
        for (String path : List.of("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness")) {
            mvc.perform(get(path)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MoneyOperationService moneyOperationService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void readsAccountByTokenLoginEvenWhenRequestContainsAnotherLogin() throws Exception {
        stubToken("ivanov", "accounts:read");

        mvc.perform(get("/accounts/me").param("login", "petrov")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.login").value("ivanov"))
                .andExpect(jsonPath("$.name").value("Иванов Иван"))
                .andExpect(jsonPath("$.birthDate").value("2001-01-01"))
                .andExpect(jsonPath("$.balance").value(100));
    }

    @Test
    void requiresAuthentication() throws Exception {
        mvc.perform(get("/accounts/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void requiresAccountsReadScope() throws Exception {
        stubToken("ivanov", "cash:write");

        mvc.perform(get("/accounts/me").header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
                .andExpect(status().isForbidden());
    }

    @Test
    void requiresUserLoginInToken() throws Exception {
        stubToken(null, "accounts:read");

        mvc.perform(get("/accounts/me").header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
                .andExpect(status().isForbidden());
    }

    @Test
    void returnsNotFoundForUserWithoutAnAccount() throws Exception {
        stubToken("sidorov", "accounts:read");

        mvc.perform(get("/accounts/me").header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.detail").value("Account not found"));
    }

    @Test
    void storesLiquibaseTablesInConfiguredSchemaAndAppliesDemoSeed() {
        Integer appliedChanges = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM accounts_test.databasechangelog WHERE id = '001-create-account-table'",
                Integer.class
        );
        Integer locks = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM accounts_test.databasechangeloglock WHERE id = 1",
                Integer.class
        );
        Integer appliedSeeds = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM accounts_test.databasechangelog WHERE id = '002-seed-demo-accounts'",
                Integer.class
        );

        assertThat(appliedChanges).isEqualTo(1);
        assertThat(locks).isEqualTo(1);
        assertThat(appliedSeeds).isEqualTo(1);
    }

    @Test
    void databaseRejectsNegativeBalances() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE accounts_test.account SET balance = -1 WHERE login = 'ivanov'"
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void listsOtherRecipientsWithoutExposingTheirBalance() throws Exception {
        stubToken("ivanov", "accounts:read");

        mvc.perform(get("/accounts/recipients").header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].login").value("petrov"))
                .andExpect(jsonPath("$[0].name").value("Петров Пётр"))
                .andExpect(jsonPath("$[0].balance").doesNotExist())
                .andExpect(jsonPath("$[0].birthDate").doesNotExist());
    }

    @Test
    void updatesOwnProfileAndEnqueuesNotificationForEachRequest() throws Exception {
        stubToken("ivanov", "accounts:write");
        String profile = """
                {"name":"Иванов Иван Иванович","birthDate":"2000-01-01"}
                """;

        mvc.perform(put("/accounts/me").header(HttpHeaders.AUTHORIZATION, "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON).content(profile))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Иванов Иван Иванович"))
                .andExpect(jsonPath("$.balance").value(100));

        mvc.perform(put("/accounts/me").header(HttpHeaders.AUTHORIZATION, "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON).content(profile))
                .andExpect(status().isOk());

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM accounts_test.profile_notification WHERE login = 'ivanov' AND sent_at IS NULL",
                Integer.class
        )).isEqualTo(2);
    }

    @Test
    void rejectsProfileForUserWhoJustTurnedEighteen() throws Exception {
        stubToken("ivanov", "accounts:write");
        LocalDate birthDate = LocalDate.now().minusYears(18);

        mvc.perform(put("/accounts/me").header(HttpHeaders.AUTHORIZATION, "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Иванов Иван","birthDate":"%s"}
                                """.formatted(birthDate)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Account holder must be older than 18"));
    }

    @Test
    void takesAndDepositsCashWithServiceScope() throws Exception {
        stubToken(null, "accounts:cash");

        mvc.perform(post("/internal/accounts/cash-operations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"operationId":"4d7b05bc-e8d6-4b13-9414-0591df9e16c3","login":"ivanov","action":"DEPOSIT","amount":20}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(120));

        mvc.perform(post("/internal/accounts/cash-operations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"operationId":"74d59ba9-7167-4e15-95fb-4b0d6df987d2","login":"ivanov","action":"WITHDRAW","amount":30}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(90));
        assertThat(balance("ivanov")).isEqualTo(90L);
    }

    @Test
    void rejectsTransferFromCashClient() throws Exception {
        stubToken(null, "accounts:cash");

        mvc.perform(post("/internal/accounts/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transferJson(20)))
                .andExpect(status().isForbidden());
    }

    @Test
    void appliesEachTransferRequest() throws Exception {
        stubToken(null, "accounts:transfer");

        mvc.perform(post("/internal/accounts/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transferJson(30)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(70));

        mvc.perform(post("/internal/accounts/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transferJson(30)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(40));

        mvc.perform(post("/internal/accounts/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transferJson(41)))
                .andExpect(status().isConflict());
        assertThat(balance("ivanov")).isEqualTo(40L);
        assertThat(balance("petrov")).isEqualTo(310L);
    }

    @Test
    void rollsBackTransferWhenRecipientBalanceWouldOverflow() throws Exception {
        jdbcTemplate.update("UPDATE accounts_test.account SET balance = ? WHERE login = ?", Long.MAX_VALUE, "petrov");
        stubToken(null, "accounts:transfer");

        mvc.perform(post("/internal/accounts/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transferJson(1)))
                .andExpect(status().isBadRequest());

        assertThat(balance("ivanov")).isEqualTo(100L);
        assertThat(balance("petrov")).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void rejectsTransferToMissingRecipient() throws Exception {
        stubToken(null, "accounts:transfer");

        mvc.perform(post("/internal/accounts/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"operationId":"c7f6f08f-6297-4927-bb7e-07796f4a8585","senderLogin":"ivanov","recipientLogin":"sidorov","amount":20}
                                """))
                .andExpect(status().isNotFound());

        assertThat(balance("ivanov")).isEqualTo(100L);
    }

    @Test
    void appliesConcurrentTransfersWithoutLosingBalanceUpdates() throws Exception {
        AccountsTransferRequest firstRequest = new AccountsTransferRequest(UUID.randomUUID(), "ivanov", "petrov", 30);
        AccountsTransferRequest secondRequest = new AccountsTransferRequest(UUID.randomUUID(), "ivanov", "petrov", 30);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<MoneyOperationResponse> first = executor.submit(() -> moneyOperationService.transfer(firstRequest));
            Future<MoneyOperationResponse> second = executor.submit(() -> moneyOperationService.transfer(secondRequest));

            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }

        assertThat(balance("ivanov")).isEqualTo(40L);
        assertThat(balance("petrov")).isEqualTo(310L);
    }

    @Test
    void appliesConcurrentRequestsWithTheSameTransferIdOnlyOnce() throws Exception {
        AccountsTransferRequest request = new AccountsTransferRequest(UUID.randomUUID(), "ivanov", "petrov", 30);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<MoneyOperationResponse> first = executor.submit(() -> {
                start.await();
                return moneyOperationService.transfer(request);
            });
            Future<MoneyOperationResponse> second = executor.submit(() -> {
                start.await();
                return moneyOperationService.transfer(request);
            });
            start.countDown();

            assertThat(first.get(10, TimeUnit.SECONDS).balance()).isEqualTo(70L);
            assertThat(second.get(10, TimeUnit.SECONDS).balance()).isEqualTo(70L);
        }

        assertThat(balance("ivanov")).isEqualTo(70L);
        assertThat(balance("petrov")).isEqualTo(280L);
    }

    @Test
    void rejectsChangingTransferParametersForAnExistingId() throws Exception {
        stubToken(null, "accounts:transfer");
        UUID id = UUID.randomUUID();

        mvc.perform(post("/internal/accounts/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transferJson(id, 30)))
                .andExpect(status().isOk());

        mvc.perform(post("/internal/accounts/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transferJson(id, 31)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value("Operation ID is already used with different parameters"));
        assertThat(balance("ivanov")).isEqualTo(70L);
        assertThat(balance("petrov")).isEqualTo(280L);
    }

    private Long balance(String login) {
        return jdbcTemplate.queryForObject(
                "SELECT balance FROM accounts_test.account WHERE login = ?", Long.class, login
        );
    }

    private String transferJson(long amount) {
        return transferJson(UUID.randomUUID(), amount);
    }

    private String transferJson(UUID id, long amount) {
        return """
                {"operationId":"%s","senderLogin":"ivanov","recipientLogin":"petrov","amount":%d}
                """.formatted(id, amount);
    }

    private void stubToken(String login, String scope) {
        Jwt.Builder token = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .subject("test-user")
                .claim("scope", scope);
        if (login != null) {
            token.claim("preferred_username", login);
        }
        when(jwtDecoder.decode("test-token")).thenReturn(token.build());
    }
}
