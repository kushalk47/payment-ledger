package com.kushalk.ledger.recon;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record BalanceReport(Instant checkedAt, List<Mismatch> mismatches) {

    public record Mismatch(UUID accountId, BigDecimal cachedBalance, BigDecimal derivedBalance, BigDecimal difference) {
    }

    public boolean clean() {
        return mismatches.isEmpty();
    }
}
