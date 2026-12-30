-- Outbox rows now carry an event type and the Kafka message key (the account id), so the relay
-- can partition by account and consumers can route by type.
ALTER TABLE outbox_events ADD COLUMN event_type  VARCHAR(40) NOT NULL DEFAULT 'TransferPosted';
ALTER TABLE outbox_events ADD COLUMN message_key VARCHAR(64);
UPDATE outbox_events SET message_key = aggregate_id;
ALTER TABLE outbox_events ALTER COLUMN message_key SET NOT NULL;
ALTER TABLE outbox_events ALTER COLUMN event_type DROP DEFAULT;
UPDATE outbox_events SET topic = 'ledger.events' WHERE sent_at IS NULL;

-- Read model built by the Kafka consumer from AccountCreated and TransferPosted events.
-- Every write is an upsert that commutes (balance += delta), so it does not matter whether an
-- account's AccountCreated or its first transfer is applied first.
CREATE TABLE account_balance_view (
    account_id     UUID PRIMARY KEY,
    owner          VARCHAR(120),
    currency       VARCHAR(3)     NOT NULL,
    balance        NUMERIC(19, 4) NOT NULL DEFAULT 0,
    transfer_count BIGINT         NOT NULL DEFAULT 0,
    updated_at     TIMESTAMPTZ    NOT NULL DEFAULT now()
);
