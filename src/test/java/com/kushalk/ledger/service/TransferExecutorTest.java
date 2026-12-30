package com.kushalk.ledger.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.kushalk.ledger.domain.Account;
import com.kushalk.ledger.domain.Direction;
import com.kushalk.ledger.domain.DomainException;
import com.kushalk.ledger.domain.Money;
import com.kushalk.ledger.outbox.OutboxEvent;
import com.kushalk.ledger.outbox.OutboxRepository;
import com.kushalk.ledger.outbox.OutboxWriter;
import com.kushalk.ledger.repo.AccountRepository;
import com.kushalk.ledger.repo.IdempotencyKey;
import com.kushalk.ledger.repo.IdempotencyKeyRepository;
import com.kushalk.ledger.repo.JournalEntryRepository;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TransferExecutorTest {

    @Mock AccountRepository accounts;
    @Mock JournalEntryRepository entries;
    @Mock OutboxRepository outbox;
    @Mock IdempotencyKeyRepository keys;

    private TransferExecutor executor;
    private Account alice;
    private Account bob;

    @BeforeEach
    void setUp() {
        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());
        executor = new TransferExecutor(accounts, entries, new OutboxWriter(outbox, json, "ledger.events"), keys, json);
        alice = new Account(UUID.randomUUID(), "alice", "USD", false);
        alice.apply(Direction.CREDIT, Money.of("100", "USD"));
        bob = new Account(UUID.randomUUID(), "bob", "USD", false);
        lenient().when(accounts.findById(alice.getId())).thenReturn(Optional.of(alice));
        lenient().when(accounts.findById(bob.getId())).thenReturn(Optional.of(bob));
    }

    @Test
    void movesMoneyAndWritesOutboxAndIdempotencyRecord() {
        TransferRequest req = new TransferRequest(alice.getId(), bob.getId(), new BigDecimal("30"), "USD", "r1", null);

        TransferResponse resp = executor.execute("key-1", "hash-1", req);

        assertThat(alice.getBalance()).isEqualByComparingTo("70");
        assertThat(bob.getBalance()).isEqualByComparingTo("30");
        assertThat(resp.reference()).isEqualTo("r1");

        ArgumentCaptor<OutboxEvent> event = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox).save(event.capture());
        assertThat(event.getValue().getTopic()).isEqualTo("ledger.events");
        assertThat(event.getValue().getPayload()).contains(resp.entryId().toString());
        assertThat(event.getValue().getEventType()).isEqualTo("TransferPosted");
        assertThat(event.getValue().getMessageKey()).isEqualTo(alice.getId().toString());

        ArgumentCaptor<IdempotencyKey> key = ArgumentCaptor.forClass(IdempotencyKey.class);
        verify(keys).saveAndFlush(key.capture());
        assertThat(key.getValue().getId()).isEqualTo("key-1");
        assertThat(key.getValue().getRequestHash()).isEqualTo("hash-1");
    }

    @Test
    void insufficientFundsWritesNothing() {
        TransferRequest req = new TransferRequest(alice.getId(), bob.getId(), new BigDecimal("500"), "USD", null, null);

        assertThatThrownBy(() -> executor.execute("k", "h", req)).isInstanceOf(DomainException.InsufficientFunds.class);

        verify(entries, never()).save(any());
        verify(outbox, never()).save(any());
        verify(keys, never()).saveAndFlush(any());
    }

    @Test
    void unknownAccountIsReported() {
        UUID ghost = UUID.randomUUID();
        when(accounts.findById(ghost)).thenReturn(Optional.empty());
        TransferRequest req = new TransferRequest(ghost, bob.getId(), BigDecimal.ONE, "USD", null, null);

        assertThatThrownBy(() -> executor.execute("k", "h", req)).isInstanceOf(DomainException.AccountNotFound.class);
    }

    @Test
    void currencyOfRequestMustMatchAccounts() {
        TransferRequest req = new TransferRequest(alice.getId(), bob.getId(), BigDecimal.ONE, "EUR", null, null);

        assertThatThrownBy(() -> executor.execute("k", "h", req)).isInstanceOf(DomainException.CurrencyMismatch.class);
    }

    @Test
    void selfTransferIsRejected() {
        TransferRequest req = new TransferRequest(alice.getId(), alice.getId(), BigDecimal.ONE, "USD", null, null);

        assertThatThrownBy(() -> executor.execute("k", "h", req)).isInstanceOf(DomainException.InvalidTransfer.class);
    }
}
