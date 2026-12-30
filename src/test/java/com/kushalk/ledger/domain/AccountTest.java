package com.kushalk.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class AccountTest {

    @Test
    void creditThenDebitUpdatesCachedBalance() {
        Account acc = new Account(UUID.randomUUID(), "alice", "USD", false);
        acc.apply(Direction.CREDIT, Money.of("100", "USD"));
        acc.apply(Direction.DEBIT, Money.of("40.25", "USD"));
        assertThat(acc.getBalance()).isEqualByComparingTo("59.75");
    }

    @Test
    void overdraftIsRejectedForCustomerAccounts() {
        Account acc = new Account(UUID.randomUUID(), "alice", "USD", false);
        acc.apply(Direction.CREDIT, Money.of("10", "USD"));
        assertThatThrownBy(() -> acc.apply(Direction.DEBIT, Money.of("10.01", "USD")))
                .isInstanceOf(DomainException.InsufficientFunds.class);
        assertThat(acc.getBalance()).isEqualByComparingTo("10");
    }

    @Test
    void systemAccountsMayGoNegative() {
        Account acc = new Account(UUID.randomUUID(), "treasury", "USD", true);
        acc.apply(Direction.DEBIT, Money.of("500", "USD"));
        assertThat(acc.getBalance()).isEqualByComparingTo("-500");
    }

    @Test
    void currencyMustMatchAccount() {
        Account acc = new Account(UUID.randomUUID(), "alice", "USD", false);
        assertThatThrownBy(() -> acc.apply(Direction.CREDIT, Money.of("1", "EUR")))
                .isInstanceOf(DomainException.CurrencyMismatch.class);
    }
}
