package com.kushalk.ledger.outbox;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Payload published to the ledger.transfers topic. eventId is the idempotency handle for consumers. */
public record TransferEvent(
        UUID eventId,
        UUID entryId,
        String reference,
        UUID fromAccountId,
        UUID toAccountId,
        BigDecimal amount,
        String currency,
        Instant occurredAt) {
}
