package com.kushalk.ledger.outbox;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;

import com.kushalk.ledger.outbox.LedgerEvent.AccountCreated;
import com.kushalk.ledger.outbox.LedgerEvent.TransferPosted;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BalanceProjectionTest {

    @Mock AccountBalanceViewRepository view;

    @Test
    void accountCreatedUpsertsOwnerAndCurrency() {
        UUID id = UUID.randomUUID();

        new BalanceProjection(view).apply(new AccountCreated(UUID.randomUUID(), id, "alice", "USD", false, Instant.now()));

        verify(view).upsertAccount(id, "alice", "USD");
    }

    @Test
    void transferDebitsSourceAndCreditsDestination() {
        UUID from = UUID.randomUUID();
        UUID to = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("25.5000");

        new BalanceProjection(view).apply(new TransferPosted(UUID.randomUUID(), UUID.randomUUID(), "r", from, to,
                amount, "USD", Instant.now()));

        InOrder order = inOrder(view);
        order.verify(view).applyDelta(from, "USD", amount.negate());
        order.verify(view).applyDelta(to, "USD", amount);
    }
}
