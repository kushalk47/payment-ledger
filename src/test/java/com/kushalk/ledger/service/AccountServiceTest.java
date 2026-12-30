package com.kushalk.ledger.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.kushalk.ledger.domain.Account;
import com.kushalk.ledger.outbox.OutboxEvent;
import com.kushalk.ledger.outbox.OutboxRepository;
import com.kushalk.ledger.outbox.OutboxWriter;
import com.kushalk.ledger.repo.AccountRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AccountServiceTest {

    @Mock AccountRepository accounts;
    @Mock OutboxRepository outbox;

    @Test
    void creatingAnAccountWritesAnAccountCreatedOutboxRow() {
        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());
        AccountService service = new AccountService(accounts, new OutboxWriter(outbox, json, "ledger.events"));
        when(accounts.save(any(Account.class))).thenAnswer(inv -> inv.getArgument(0));

        Account account = service.create("alice", "USD", false);

        ArgumentCaptor<OutboxEvent> row = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox).save(row.capture());
        assertThat(row.getValue().getEventType()).isEqualTo("AccountCreated");
        assertThat(row.getValue().getMessageKey()).isEqualTo(account.getId().toString());
        assertThat(row.getValue().getTopic()).isEqualTo("ledger.events");
        assertThat(row.getValue().getPayload()).contains("alice");
    }
}
