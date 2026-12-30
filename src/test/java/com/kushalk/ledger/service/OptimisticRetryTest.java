package com.kushalk.ledger.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.kushalk.ledger.domain.DomainException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;

class OptimisticRetryTest {

    private final List<Long> sleeps = new ArrayList<>();
    private final OptimisticRetry retry = new OptimisticRetry(3, sleeps::add);

    @Test
    void returnsImmediatelyWhenNoConflict() {
        assertThat(retry.run(() -> "ok")).isEqualTo("ok");
        assertThat(sleeps).isEmpty();
    }

    @Test
    void retriesAfterConflictThenSucceeds() {
        AtomicInteger calls = new AtomicInteger();
        String result = retry.run(() -> {
            if (calls.incrementAndGet() < 3) {
                throw new OptimisticLockingFailureException("stale");
            }
            return "done";
        });
        assertThat(result).isEqualTo("done");
        assertThat(calls).hasValue(3);
        assertThat(sleeps).hasSize(2);
    }

    @Test
    void givesUpAfterMaxAttempts() {
        AtomicInteger calls = new AtomicInteger();
        assertThatThrownBy(() -> retry.run(() -> {
            calls.incrementAndGet();
            throw new OptimisticLockingFailureException("stale");
        })).isInstanceOf(DomainException.ConcurrentUpdate.class);
        assertThat(calls).hasValue(3);
    }

    @Test
    void doesNotRetryOtherErrors() {
        AtomicInteger calls = new AtomicInteger();
        assertThatThrownBy(() -> retry.run(() -> {
            calls.incrementAndGet();
            throw new DomainException.InsufficientFunds("no");
        })).isInstanceOf(DomainException.InsufficientFunds.class);
        assertThat(calls).hasValue(1);
    }

    @Test
    void rejectsZeroAttempts() {
        assertThatThrownBy(() -> new OptimisticRetry(0, ms -> { })).isInstanceOf(IllegalArgumentException.class);
    }
}
