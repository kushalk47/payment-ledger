package com.kushalk.ledger.outbox;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Domain events published to Kafka. The JSON carries a {@code type} discriminator; eventId is the
 * idempotency handle for consumers. Rows written before the discriminator existed were all
 * transfers, hence the default implementation.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type", defaultImpl = LedgerEvent.TransferPosted.class)
@JsonSubTypes({
        @JsonSubTypes.Type(value = LedgerEvent.AccountCreated.class, name = "AccountCreated"),
        @JsonSubTypes.Type(value = LedgerEvent.TransferPosted.class, name = "TransferPosted")
})
public sealed interface LedgerEvent {

    UUID eventId();

    Instant occurredAt();

    /** Name stored in the outbox row and sent as a Kafka header. */
    String eventType();

    /** Id of the entity the event is about (account or journal entry). */
    String aggregateId();

    /** Kafka message key: events for one account land on one partition, so they stay ordered. */
    String partitionKey();

    record AccountCreated(UUID eventId, UUID accountId, String owner, String currency, boolean allowNegative,
                          Instant occurredAt) implements LedgerEvent {
        @Override public String eventType() { return "AccountCreated"; }
        @Override public String aggregateId() { return accountId.toString(); }
        @Override public String partitionKey() { return accountId.toString(); }
    }

    /** A balanced debit/credit pair was committed. Keyed by the debited account. */
    record TransferPosted(UUID eventId, UUID entryId, String reference, UUID fromAccountId, UUID toAccountId,
                          BigDecimal amount, String currency, Instant occurredAt) implements LedgerEvent {
        @Override public String eventType() { return "TransferPosted"; }
        @Override public String aggregateId() { return entryId.toString(); }
        @Override public String partitionKey() { return fromAccountId.toString(); }
    }
}
