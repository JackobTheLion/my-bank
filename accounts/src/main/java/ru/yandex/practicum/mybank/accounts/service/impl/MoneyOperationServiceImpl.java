package ru.yandex.practicum.mybank.accounts.service.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.mybank.accounts.exception.AccountConflictException;
import ru.yandex.practicum.mybank.accounts.exception.AccountNotFoundException;
import ru.yandex.practicum.mybank.accounts.exception.InvalidAccountOperationException;
import ru.yandex.practicum.mybank.accounts.exception.OperationIdConflictException;
import ru.yandex.practicum.mybank.accounts.mapper.MoneyOperationResultMapper;
import ru.yandex.practicum.mybank.accounts.model.Account;
import ru.yandex.practicum.mybank.accounts.model.MoneyOperationResult;
import ru.yandex.practicum.mybank.accounts.model.MoneyOperationType;
import ru.yandex.practicum.mybank.accounts.repository.AccountRepository;
import ru.yandex.practicum.mybank.accounts.repository.MoneyOperationResultRepository;
import ru.yandex.practicum.mybank.accounts.service.MoneyOperationService;
import ru.yandex.practicum.mybank.commons.dto.AccountsCashOperationRequest;
import ru.yandex.practicum.mybank.commons.dto.AccountsTransferRequest;
import ru.yandex.practicum.mybank.commons.dto.CashAction;
import ru.yandex.practicum.mybank.commons.dto.MoneyOperationResponse;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(noRollbackFor = {
        AccountNotFoundException.class, InvalidAccountOperationException.class, AccountConflictException.class
})
public class MoneyOperationServiceImpl implements MoneyOperationService {

    private final AccountRepository accountRepository;
    private final MoneyOperationResultRepository resultRepository;
    private final MoneyOperationResultMapper resultMapper;

    @Override
    public MoneyOperationResponse applyCashOperation(AccountsCashOperationRequest request) {
        MoneyOperationType type = request.action() == CashAction.DEPOSIT
                ? MoneyOperationType.DEPOSIT : MoneyOperationType.WITHDRAW;
        return execute(request.operationId(), request.login(), null, type, request.amount());
    }

    @Override
    public MoneyOperationResponse transfer(AccountsTransferRequest request) {
        return execute(request.operationId(), request.senderLogin(), request.recipientLogin(),
                MoneyOperationType.TRANSFER, request.amount());
    }

    private MoneyOperationResponse execute(UUID id, String login, String recipientLogin,
                                           MoneyOperationType type, long amount) {
        int inserted = resultRepository.insertIfAbsent(id, login, recipientLogin, type.name(), amount);
        MoneyOperationResult operation = resultRepository.findById(id).orElseThrow();
        if (inserted == 1) {
            applyNewOperation(operation);
        } else {
            checkReplay(operation, login, recipientLogin, type, amount);
        }
        return resultMapper.toResponse(operation);
    }

    private void checkReplay(MoneyOperationResult operation, String login, String recipientLogin,
                             MoneyOperationType type, long amount) {
        if (!operation.getLogin().equals(login) || !Objects.equals(operation.getRecipientLogin(), recipientLogin)
                || operation.getOperationType() != type || operation.getAmount() != amount) {
            throw new OperationIdConflictException();
        }
        if (operation.getFailure() != null) {
            throw operation.getFailure().toException(operation.getErrorMessage());
        }
    }

    private void applyNewOperation(MoneyOperationResult operation) {
        try {
            long balance = switch (operation.getOperationType()) {
                case DEPOSIT, WITHDRAW -> changeCashBalance(operation);
                case TRANSFER -> transferBalance(operation);
            };
            operation.complete(balance);
        } catch (AccountNotFoundException | InvalidAccountOperationException | AccountConflictException exception) {
            operation.reject(exception);
            throw exception;
        }
    }

    private long changeCashBalance(MoneyOperationResult operation) {
        Account account = accountRepository.findLockedByLogin(operation.getLogin())
                .orElseThrow(AccountNotFoundException::new);
        if (operation.getOperationType() == MoneyOperationType.DEPOSIT) {
            account.deposit(operation.getAmount());
        } else {
            account.withdraw(operation.getAmount());
        }
        return account.getBalance();
    }

    private long transferBalance(MoneyOperationResult operation) {
        String senderLogin = operation.getLogin();
        String recipientLogin = operation.getRecipientLogin();
        if (senderLogin.equals(recipientLogin)) {
            throw new InvalidAccountOperationException("Sender and recipient must differ");
        }

        List<Account> accounts = accountRepository.findLockedByLoginInOrderById(List.of(senderLogin, recipientLogin));
        if (accounts.size() != 2) {
            throw new AccountNotFoundException();
        }
        boolean senderFirst = accounts.getFirst().getLogin().equals(senderLogin);
        Account sender = senderFirst ? accounts.getFirst() : accounts.getLast();
        Account recipient = senderFirst ? accounts.getLast() : accounts.getFirst();

        sender.transferTo(recipient, operation.getAmount());
        return sender.getBalance();
    }
}
