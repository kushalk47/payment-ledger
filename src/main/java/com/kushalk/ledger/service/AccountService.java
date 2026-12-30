package com.kushalk.ledger.service;

import com.kushalk.ledger.domain.Account;
import com.kushalk.ledger.domain.DomainException;
import com.kushalk.ledger.outbox.LedgerEvent.AccountCreated;
import com.kushalk.ledger.outbox.OutboxWriter;
import com.kushalk.ledger.repo.AccountRepository;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {

    private final AccountRepository accounts;
    private final OutboxWriter outbox;

    public AccountService(AccountRepository accounts, OutboxWriter outbox) {
        this.accounts = accounts;
        this.outbox = outbox;
    }

    @Transactional
    public Account create(String owner, String currency, boolean allowNegative) {
        Account account = accounts.save(new Account(UUID.randomUUID(), owner, currency, allowNegative));
        outbox.record(new AccountCreated(UUID.randomUUID(), account.getId(), owner, currency, allowNegative, Instant.now()));
        return account;
    }

    @Transactional(readOnly = true)
    public Account get(UUID id) {
        return accounts.findById(id).orElseThrow(() -> new DomainException.AccountNotFound("account " + id + " not found"));
    }
}
