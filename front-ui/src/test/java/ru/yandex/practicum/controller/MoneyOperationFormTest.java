package ru.yandex.practicum.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import ru.yandex.practicum.config.KeycloakClientConfiguration;
import ru.yandex.practicum.controller.impl.MainControllerImpl;
import ru.yandex.practicum.exception.MoneyOperationRejectedException;
import ru.yandex.practicum.mybank.commons.dto.*;
import ru.yandex.practicum.service.AccountsClient;
import ru.yandex.practicum.service.MoneyOperationsClient;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(MainControllerImpl.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(KeycloakClientConfiguration.class)
class MoneyOperationFormTest {

    private static final Pattern OPERATION_ID = Pattern.compile("name=\"operationId\" value=\"([0-9a-f-]+)\"");

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AccountsClient accounts;

    @MockitoBean
    private MoneyOperationsClient operations;

    @BeforeEach
    void stubAccountPage() {
        when(accounts.getCurrentAccount()).thenReturn(new AccountResponse("ivanov", "Иванов Иван", LocalDate.of(1999, 1, 1), 100));
        when(accounts.listRecipients()).thenReturn(List.of(new AccountRecipientResponse("petrov", "Петров Пётр")));
    }

    @Test
    void cashFormKeepsItsIdWhenTheOutcomeIsUnknown() throws Exception {
        List<UUID> initialIds = operationIds(mvc.perform(get("/account")).andExpect(status().isOk()).andReturn());
        assertThat(initialIds).hasSize(2).doesNotHaveDuplicates();
        UUID cashId = initialIds.getFirst();
        CashOperationRequest request = new CashOperationRequest(cashId, CashAction.DEPOSIT, 20);
        doThrow(new MoneyOperationRejectedException("Результат не подтверждён", null, true))
                .doNothing().when(operations).applyCashOperation(request);

        MvcResult failed = mvc.perform(post("/cash").param("operationId", cashId.toString())
                        .param("action", "DEPOSIT").param("amount", "20"))
                .andExpect(status().isOk()).andReturn();

        UUID retryId = operationIds(failed).getFirst();
        assertThat(retryId).isEqualTo(cashId);
        mvc.perform(post("/cash").param("operationId", retryId.toString())
                        .param("action", "DEPOSIT").param("amount", "20"))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    void transferFormGetsANewIdAfterAConfirmedRejection() throws Exception {
        UUID id = UUID.randomUUID();
        TransferRequest request = new TransferRequest(id, "petrov", 200);
        doThrow(new MoneyOperationRejectedException("Недостаточно средств", null, false))
                .when(operations).transfer(request);

        MvcResult rejected = mvc.perform(post("/transfer").param("operationId", id.toString())
                        .param("recipientLogin", "petrov").param("amount", "200"))
                .andExpect(status().isOk()).andReturn();

        verify(operations).transfer(request);
        assertThat(operationIds(rejected)).hasSize(2).doesNotContain(id);
    }

    private List<UUID> operationIds(MvcResult result) throws Exception {
        return OPERATION_ID.matcher(result.getResponse().getContentAsString()).results()
                .map(match -> match.group(1))
                .map(UUID::fromString)
                .toList();
    }
}
