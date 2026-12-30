package com.kushalk.ledger.repo;

import java.math.BigDecimal;
import java.util.UUID;

/** An account whose cached balance disagrees with the sum of its postings. */
public interface BalanceDrift {
    UUID getAccountId();

    BigDecimal getCachedBalance();

    BigDecimal getDerivedBalance();
}
