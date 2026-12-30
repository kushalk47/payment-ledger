package com.kushalk.ledger.service;

import com.kushalk.ledger.domain.DomainException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import org.springframework.dao.OptimisticLockingFailureException;

/**
 * Re-runs a unit of work when another transaction bumped an account's @Version first.
 * Bounded, with jittered exponential backoff, so a hot account degrades into a 409
 * instead of spinning forever.
 */
public class OptimisticRetry {

    private final int maxAttempts;
    private final LongConsumer sleeper;

    public OptimisticRetry(int maxAttempts, LongConsumer sleeper) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be >= 1");
        }
        this.maxAttempts = maxAttempts;
        this.sleeper = sleeper;
    }

    public static OptimisticRetry withBackoff(int maxAttempts) {
        return new OptimisticRetry(maxAttempts, millis -> {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    public <T> T run(Supplier<T> work) {
        for (int attempt = 1; ; attempt++) {
            try {
                return work.get();
            } catch (OptimisticLockingFailureException e) {
                if (attempt >= maxAttempts) {
                    throw new DomainException.ConcurrentUpdate(
                            "account was modified concurrently; gave up after " + attempt + " attempts");
                }
                long base = 5L << Math.min(attempt, 6);
                sleeper.accept(base + ThreadLocalRandom.current().nextLong(base));
            }
        }
    }
}
