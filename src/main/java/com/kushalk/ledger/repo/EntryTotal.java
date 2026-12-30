package com.kushalk.ledger.repo;

import java.math.BigDecimal;

public record EntryTotal(String reference, String currency, BigDecimal total) {
}
