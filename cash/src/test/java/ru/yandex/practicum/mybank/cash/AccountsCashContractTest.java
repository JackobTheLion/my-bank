package ru.yandex.practicum.mybank.cash;

import com.github.tomakehurst.wiremock.client.WireMock;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.contract.stubrunner.spring.AutoConfigureStubRunner;
import org.springframework.cloud.contract.stubrunner.spring.StubRunnerPort;
import org.springframework.cloud.contract.stubrunner.spring.StubRunnerProperties;
import org.springframework.http.HttpStatus;
import ru.yandex.practicum.mybank.cash.exception.OperationRejectedException;
import ru.yandex.practicum.mybank.cash.exception.OperationUnavailableException;
import ru.yandex.practicum.mybank.cash.service.CashOperationService;
import ru.yandex.practicum.mybank.commons.dto.CashAction;
import ru.yandex.practicum.mybank.commons.dto.CashOperationRequest;
import ru.yandex.practicum.mybank.commons.dto.MoneyOperationResponse;

import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

@SpringBootTest(properties = {
        "spring.config.location=classpath:/application-test.yaml",
        "accounts.base-url=http://127.0.0.1:${stubrunner.runningstubs.accounts.port}",
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost/unused",
        "spring.security.oauth2.client.registration.cash.provider=keycloak",
        "spring.security.oauth2.client.registration.cash.client-id=cash",
        "spring.security.oauth2.client.registration.cash.client-secret=contract-test-secret",
        "spring.security.oauth2.client.registration.cash.authorization-grant-type=client_credentials",
        "spring.security.oauth2.client.provider.keycloak.token-uri=http://127.0.0.1:${stubrunner.runningstubs.accounts.port}/token"
})
@AutoConfigureStubRunner(ids = "ru.yandex.practicum:accounts", stubsMode = StubRunnerProperties.StubsMode.CLASSPATH)
class AccountsCashContractTest {

    @Autowired
    private CashOperationService cashOperations;

    @Autowired
    private MeterRegistry metrics;

    @StubRunnerPort("accounts")
    private int accountsStubPort;

    @BeforeEach
    void stubClientCredentialsToken() {
        WireMock stub = new WireMock("127.0.0.1", accountsStubPort);
        stub.register(post(urlEqualTo("/token"))
                .withRequestBody(containing("grant_type=client_credentials"))
                .willReturn(okJson("""
                        {"access_token":"cash-test-token","token_type":"Bearer","expires_in":300}
                        """)));
    }

    @Test
    void depositsCashThroughTheAccountsContract() {
        CashOperationRequest request = new CashOperationRequest(UUID.fromString("a597a9e6-8842-4e18-84fc-a70412dac754"), CashAction.DEPOSIT, 25);
        MoneyOperationResponse response = cashOperations.applyCashOperation("ivanov", request);
        assertThat(response.balance()).isEqualTo(125L);
    }

    @ParameterizedTest
    @CsvSource({"200, ACCOUNTS_EMPTY_RESPONSE", "503, ACCOUNTS_HTTP_ERROR"})
    void keepsTheAccountsStatusWhenTheOperationIsPostponed(int status, String reason) {
        UUID id = UUID.randomUUID();
        WireMock stub = new WireMock("127.0.0.1", accountsStubPort);
        stub.register(post(urlEqualTo("/internal/accounts/cash-operations"))
                .withRequestBody(matchingJsonPath("$.operationId", equalTo(id.toString())))
                .willReturn(aResponse().withStatus(status)));

        assertThatExceptionOfType(OperationUnavailableException.class)
                .isThrownBy(() -> cashOperations.applyCashOperation("ivanov", new CashOperationRequest(id, CashAction.DEPOSIT, 25)))
                .withMessage("Money operation outcome could not be confirmed")
                .satisfies(exception -> {
                    assertThat(exception.getReason()).isEqualTo(reason);
                    assertThat(exception.getUpstreamStatus()).isEqualTo(status);
                });
    }

    @Test
    void reportsInsufficientFundsAndCountsTheRejectedWithdrawalOnce() {
        CashOperationRequest request = new CashOperationRequest(UUID.fromString("da2ba2bf-749e-4023-b17e-0870784a191d"), CashAction.WITHDRAW, 101);
        for (int attempt = 0; attempt < 2; attempt++) {
            assertThatExceptionOfType(OperationRejectedException.class)
                    .isThrownBy(() -> cashOperations.applyCashOperation("ivanov", request))
                    .satisfies(exception -> assertThat(exception.getStatus()).isEqualTo(HttpStatus.CONFLICT))
                    .withMessage("Insufficient funds");
            assertThat(metrics.get("bank.cash.withdrawal.failures").tag("login", "ivanov").counter().count())
                    .isEqualTo(1);
        }
    }
}
