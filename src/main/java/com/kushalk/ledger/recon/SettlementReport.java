package com.kushalk.ledger.recon;

import java.math.BigDecimal;
import java.util.List;

public record SettlementReport(int rows, int matched, List<Discrepancy> discrepancies) {

    public enum Type { MISSING_INTERNAL, AMOUNT_MISMATCH, CURRENCY_MISMATCH, DUPLICATE_IN_FILE, INVALID_ROW }

    /** line is 1-based and counts the header, so it matches what an editor shows. */
    public record Discrepancy(int line, String reference, Type type, BigDecimal external, BigDecimal internal, String detail) {
    }
}
