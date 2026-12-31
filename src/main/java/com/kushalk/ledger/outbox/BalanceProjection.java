package com.kushalk.ledger.outbox;

import com.kushalk.ledger.outbox.LedgerEvent.AccountCreated;
import com.kushalk.ledger.outbox.LedgerEvent.TransferPosted;
import org.springframework.stereotype.Component;

/** Applies ledger events to the account_balance_view read model. Callers provide the transaction. */
@Component
public class BalanceProjection {

    private final AccountBalanceViewRepository view;

    public BalanceProjection(AccountBalanceViewRepository view) {
        this.view = view;
    }

    public void apply(LedgerEvent event) {
        switch (event) {
            case AccountCreated e -> view.upsertAccount(e.accountId(), e.owner(), e.currency());
            case TransferPosted e -> {
                view.applyDelta(e.fromAccountId(), e.currency(), e.amount().negate());
                view.applyDelta(e.toAccountId(), e.currency(), e.amount());
            }
        }
    }
}
