package com.kushalk.ledger.domain;

/** Base type for business-rule violations; mapped to problem+json by the web layer. */
public class DomainException extends RuntimeException {
    public DomainException(String message) {
        super(message);
    }

    public static class InsufficientFunds extends DomainException {
        public InsufficientFunds(String message) { super(message); }
    }

    public static class AccountNotFound extends DomainException {
        public AccountNotFound(String message) { super(message); }
    }

    public static class UnbalancedEntry extends DomainException {
        public UnbalancedEntry(String message) { super(message); }
    }

    public static class CurrencyMismatch extends DomainException {
        public CurrencyMismatch(String message) { super(message); }
    }

    public static class InvalidTransfer extends DomainException {
        public InvalidTransfer(String message) { super(message); }
    }

    public static class IdempotencyConflict extends DomainException {
        public IdempotencyConflict(String message) { super(message); }
    }

    public static class ConcurrentUpdate extends DomainException {
        public ConcurrentUpdate(String message) { super(message); }
    }

    public static class RateLimited extends DomainException {
        private final long retryAfterSeconds;

        public RateLimited(long retryAfterSeconds) {
            super("rate limit exceeded");
            this.retryAfterSeconds = retryAfterSeconds;
        }

        public long retryAfterSeconds() { return retryAfterSeconds; }
    }
}
