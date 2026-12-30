package com.kushalk.ledger.service;

import com.kushalk.ledger.domain.Account;
import com.kushalk.ledger.domain.DomainException;
import com.kushalk.ledger.repo.AccountRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {

    private final AccountRepository accounts;

    public AccountService(AccountRepository accounts) {
        this.accounts = accounts;
    }

    @Transactional
    public Account create(String owner, String currency, boolean allowNegative) {
        return accounts.save(new Account(UUID.randomUUID(), owner, currency, allowNegative));
    }

    @Transactional(readOnly = true)
    public Account get(UUID id) {
        return accounts.findById(id).orElseThrow(() -> new DomainException.AccountNotFound("account " + id + " not found"));
    }
}
