package com.kushalk.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class JournalEntryTest {

    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();

    @Test
    void transferProducesBalancedDebitAndCredit() {
        JournalEntry e = JournalEntry.transfer("ref", a, b, Money.of("25.50", "USD"), null);
        assertThat(e.getPostings()).hasSize(2);
        assertThat(e.total(Direction.DEBIT)).isEqualByComparingTo(e.total(Direction.CREDIT));
    }

    @Test
    void unbalancedEntryIsRejected() {
        JournalEntry e = JournalEntry.draft("ref", "USD", null)
                .post(a, Direction.DEBIT, Money.of("10", "USD"))
                .post(b, Direction.CREDIT, Money.of("9", "USD"));
        assertThatThrownBy(e::assertBalanced).isInstanceOf(DomainException.UnbalancedEntry.class);
    }

    @Test
    void singleLegIsRejected() {
        JournalEntry e = JournalEntry.draft("ref", "USD", null).post(a, Direction.DEBIT, Money.of("1", "USD"));
        assertThatThrownBy(e::assertBalanced).isInstanceOf(DomainException.UnbalancedEntry.class);
    }

    @Test
    void mixedCurrencyLegsAreRejected() {
        JournalEntry e = JournalEntry.draft("ref", "USD", null)
                .post(a, Direction.DEBIT, Money.of("10", "USD"))
                .post(b, Direction.CREDIT, Money.of("10", "EUR"));
        assertThatThrownBy(e::assertBalanced).isInstanceOf(DomainException.CurrencyMismatch.class);
    }

    @Test
    void sameAccountTransferIsRejected() {
        assertThatThrownBy(() -> JournalEntry.transfer("r", a, a, Money.of("1", "USD"), null))
                .isInstanceOf(DomainException.InvalidTransfer.class);
    }

    @Test
    void zeroAmountIsRejected() {
        assertThatThrownBy(() -> JournalEntry.transfer("r", a, b, Money.of("0", "USD"), null))
                .isInstanceOf(DomainException.InvalidTransfer.class);
    }
}
