package com.kushalk.ledger.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kushalk.ledger.domain.Account;
import com.kushalk.ledger.domain.Direction;
import com.kushalk.ledger.domain.DomainException;
import com.kushalk.ledger.domain.JournalEntry;
import com.kushalk.ledger.domain.Money;
import com.kushalk.ledger.outbox.OutboxEvent;
import com.kushalk.ledger.outbox.OutboxRepository;
import com.kushalk.ledger.outbox.TransferEvent;
import com.kushalk.ledger.repo.AccountRepository;
import com.kushalk.ledger.repo.IdempotencyKey;
import com.kushalk.ledger.repo.IdempotencyKeyRepository;
import com.kushalk.ledger.repo.JournalEntryRepository;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * One attempt at a transfer, in a single transaction: postings, cached balances, outbox row
 * and idempotency record commit together or not at all. Retries live in {@link TransferService}
 * because a retry needs a fresh transaction (and fresh entity versions).
 */
@Service
public class TransferExecutor {

    private final AccountRepository accounts;
    private final JournalEntryRepository entries;
    private final OutboxRepository outbox;
    private final IdempotencyKeyRepository idempotencyKeys;
    private final ObjectMapper json;
    private final String topic;

    public TransferExecutor(AccountRepository accounts, JournalEntryRepository entries, OutboxRepository outbox,
                            IdempotencyKeyRepository idempotencyKeys, ObjectMapper json,
                            @Value("${ledger.outbox.topic}") String topic) {
        this.accounts = accounts;
        this.entries = entries;
        this.outbox = outbox;
        this.idempotencyKeys = idempotencyKeys;
        this.json = json;
        this.topic = topic;
    }

    @Transactional
    public TransferResponse execute(String idempotencyKey, String requestHash, TransferRequest req) {
        Money money = new Money(req.amount(), req.currency());
        Account from = load(req.fromAccountId());
        Account to = load(req.toAccountId());

        String reference = req.reference() != null ? req.reference() : UUID.randomUUID().toString();
        JournalEntry entry = JournalEntry.transfer(reference, from.getId(), to.getId(), money, req.description());

        from.apply(Direction.DEBIT, money);
        to.apply(Direction.CREDIT, money);
        entries.save(entry);
        // flush here so a stale @Version surfaces inside this attempt
        accounts.saveAllAndFlush(java.util.List.of(from, to));

        TransferResponse response = new TransferResponse(entry.getId(), reference, from.getId(), to.getId(),
                money.amount(), money.currency(), entry.getCreatedAt());
        TransferEvent event = new TransferEvent(UUID.randomUUID(), entry.getId(), reference, from.getId(),
                to.getId(), money.amount(), money.currency(), Instant.now());

        outbox.save(new OutboxEvent(event.eventId(), entry.getId().toString(), topic, write(event)));
        idempotencyKeys.saveAndFlush(new IdempotencyKey(idempotencyKey, requestHash, 201, write(response)));
        return response;
    }

    private Account load(UUID id) {
        return accounts.findById(id).orElseThrow(() -> new DomainException.AccountNotFound("account " + id + " not found"));
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot serialise " + value.getClass().getSimpleName(), e);
        }
    }
}
