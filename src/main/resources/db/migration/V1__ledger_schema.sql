CREATE TABLE accounts (
    id             UUID PRIMARY KEY,
    owner          VARCHAR(120)   NOT NULL,
    currency       VARCHAR(3)        NOT NULL,
    balance        NUMERIC(19, 4) NOT NULL DEFAULT 0,
    allow_negative BOOLEAN        NOT NULL DEFAULT FALSE,
    version        BIGINT         NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    -- cached balance may only go below zero for system accounts
    CONSTRAINT accounts_balance_nonneg CHECK (allow_negative OR balance >= 0)
);

CREATE TABLE journal_entries (
    id          UUID PRIMARY KEY,
    reference   VARCHAR(120)   NOT NULL,
    currency    VARCHAR(3)        NOT NULL,
    description VARCHAR(255),
    created_at  TIMESTAMPTZ    NOT NULL DEFAULT now()
);
CREATE INDEX journal_entries_reference_idx ON journal_entries (reference);

CREATE TABLE postings (
    id         UUID PRIMARY KEY,
    entry_id   UUID           NOT NULL REFERENCES journal_entries (id),
    account_id UUID           NOT NULL REFERENCES accounts (id),
    direction  VARCHAR(6)     NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    amount     NUMERIC(19, 4) NOT NULL CHECK (amount > 0),
    currency   VARCHAR(3)        NOT NULL
);
CREATE INDEX postings_entry_idx ON postings (entry_id);
CREATE INDEX postings_account_idx ON postings (account_id);

-- Debits must equal credits per journal entry. A row-level CHECK cannot see sibling
-- rows, so this is a deferred constraint trigger evaluated at commit time.
CREATE FUNCTION assert_entry_balanced() RETURNS trigger AS $$
DECLARE
    debits  NUMERIC;
    credits NUMERIC;
BEGIN
    SELECT COALESCE(SUM(amount) FILTER (WHERE direction = 'DEBIT'), 0),
           COALESCE(SUM(amount) FILTER (WHERE direction = 'CREDIT'), 0)
      INTO debits, credits
      FROM postings WHERE entry_id = NEW.entry_id;
    IF debits <> credits THEN
        RAISE EXCEPTION 'journal entry % is unbalanced: debits %, credits %', NEW.entry_id, debits, credits;
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER postings_balanced
    AFTER INSERT OR UPDATE ON postings
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION assert_entry_balanced();

CREATE TABLE idempotency_keys (
    idem_key        VARCHAR(200) PRIMARY KEY,
    request_hash    VARCHAR(64)    NOT NULL,
    response_status INT         NOT NULL,
    response_body   TEXT        NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE outbox_events (
    id           UUID PRIMARY KEY,
    aggregate_id VARCHAR(64)  NOT NULL,
    topic        VARCHAR(120) NOT NULL,
    payload      TEXT         NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    sent_at      TIMESTAMPTZ
);
CREATE INDEX outbox_unsent_idx ON outbox_events (created_at) WHERE sent_at IS NULL;

CREATE TABLE processed_messages (
    message_id   UUID PRIMARY KEY,
    consumer     VARCHAR(80) NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
