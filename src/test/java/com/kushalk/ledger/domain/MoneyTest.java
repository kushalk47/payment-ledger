package com.kushalk.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class MoneyTest {

    @Test
    void normalisesScaleSoEqualAmountsCompareEqual() {
        assertThat(Money.of("10", "USD")).isEqualTo(Money.of("10.0000", "USD"));
    }

    @Test
    void rejectsMoreThanFourDecimals() {
        assertThatThrownBy(() -> Money.of("1.00001", "USD")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnknownCurrency() {
        assertThatThrownBy(() -> Money.of("1", "XXQ")).hasMessageContaining("unknown currency");
    }

    @Test
    void addsWithoutFloatingPointDrift() {
        Money sum = Money.of("0.1", "EUR").plus(Money.of("0.2", "EUR"));
        assertThat(sum.amount()).isEqualByComparingTo(new BigDecimal("0.3"));
    }

    @Test
    void refusesToMixCurrencies() {
        assertThatThrownBy(() -> Money.of("1", "USD").plus(Money.of("1", "EUR")))
                .hasMessageContaining("currency mismatch");
    }
}
