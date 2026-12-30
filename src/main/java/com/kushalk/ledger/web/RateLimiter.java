package com.kushalk.ledger.web;

public interface RateLimiter {

    Decision tryAcquire(String clientKey);

    record Decision(boolean allowed, long retryAfterSeconds) {
        public static Decision permit() { return new Decision(true, 0); }
    }
}
