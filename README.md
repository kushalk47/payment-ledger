# payment-ledger

A double-entry payment ledger service. Money moves between accounts as balanced journal entries; transfers are idempotent, safe under concurrent updates, and publish events through a transactional outbox.

Java 21, Spring Boot 3.5, PostgreSQL, Kafka, Redis.

## Architecture

```mermaid
flowchart LR
    Client -->|POST /accounts, POST /transfers<br/>Idempotency-Key| API[REST API]
    API -->|rate limit| Redis[(Redis)]
    API --> TS[TransferService<br/>idempotency + retry]
    TS --> TX[TransferExecutor / AccountService<br/>one DB transaction]
    TX --> PG[(PostgreSQL<br/>accounts, entries, postings,<br/>idempotency_keys, outbox_events)]
    Relay[OutboxRelay<br/>scheduled] -->|read unsent, FOR UPDATE SKIP LOCKED| PG
    Relay -->|"idempotent producer, key = account id"| Kafka[[Kafka: ledger.events]]
    Kafka --> Consumer[LedgerEventConsumer]
    Consumer -->|claim event id + upsert, one transaction| View[(processed_messages,<br/>account_balance_view)]
    Consumer -.->|retries with backoff exhausted,<br/>or unparseable payload| DLT[[ledger.events.DLT]]
    View --- PG
    Recon[Reconciliation job + CSV import] --> PG
    API -->|GET /projections/accounts/id| View
```

One transfer commits, in a single transaction: two postings (debit and credit), both cached balance updates, an outbox row, and the idempotency record. If any part fails, none of it is visible.

## Data model

| Table | Purpose |
| --- | --- |
| `accounts` | Owner, currency, cached `balance` (credits minus debits), `version` for optimistic locking |
| `journal_entries` | One row per transfer, with a client `reference` |
| `postings` | Debit/credit legs. `amount > 0` is a CHECK; per-entry balance is a deferred constraint trigger |
| `idempotency_keys` | Key, SHA-256 of the request, stored response |
| `outbox_events` | Events awaiting publication (`sent_at IS NULL`), with `event_type` and the Kafka `message_key` |
| `processed_messages` | Event ids the consumer has already handled |
| `account_balance_view` | Read model built from Kafka events: owner, currency, balance, transfer count |

Customer accounts cannot go negative (DB CHECK plus a domain rule); accounts created with `allowNegative` (treasury or settlement accounts) can, which is how you fund customers.

## Running

```bash
docker compose up --build        # app on :8080, plus postgres, kafka (KRaft), redis
```

```bash
# create a funding account and a customer
curl -s -X POST localhost:8080/accounts -H 'Content-Type: application/json' \
  -d '{"owner":"treasury","currency":"USD","allowNegative":true}'
curl -s -X POST localhost:8080/accounts -H 'Content-Type: application/json' \
  -d '{"owner":"alice","currency":"USD"}'

# transfer (repeat the same call: same response, header Idempotent-Replay: true)
curl -s -X POST localhost:8080/transfers -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: 6f1c-demo-1' \
  -d '{"fromAccountId":"<treasury>","toAccountId":"<alice>","amount":100.00,"currency":"USD","reference":"fund-1"}'

curl -s localhost:8080/reconciliation/balances
```

- OpenAPI UI: `http://localhost:8080/swagger-ui.html`
- Metrics: `http://localhost:8080/actuator/prometheus` (`ledger_transfers_total{outcome}`, `ledger_outbox_pending`, `ledger_reconciliation_mismatches`, ...)

Configuration is by environment variable; see `.env.example`.

## Endpoints

| Method | Path | Notes |
| --- | --- | --- |
| POST | `/accounts` | Create an account |
| GET | `/accounts/{id}` | Cached balance and version |
| POST | `/transfers` | Requires `Idempotency-Key`; rate limited |
| GET | `/projections/accounts/{id}` | Balance read model built from Kafka; eventually consistent, 404 until the first event is consumed |
| GET | `/reconciliation/balances` | Run the balance check now |
| GET | `/reconciliation/balances/last` | Most recent run, scheduled or manual |
| POST | `/reconciliation/settlements` | Multipart CSV `file` with header `reference,amount,currency` |

Errors are `application/problem+json`: 400 validation, 404 unknown account, 409 idempotency-key reuse or exhausted retries, 422 insufficient funds or currency mismatch, 429 rate limited (with `Retry-After`).

## Events and Kafka

Two event types are published to the `ledger.events` topic, as JSON with a `type` discriminator:

| Event | Written when | Message key |
| --- | --- | --- |
| `AccountCreated` | `POST /accounts` commits | the new account id |
| `TransferPosted` | `POST /transfers` commits | the debited account id |

- **Outbox.** `OutboxWriter` inserts the event into `outbox_events` inside the same transaction as the account or journal entry (`Propagation.MANDATORY`, so it cannot be called outside one). `OutboxRelay` reads unsent rows in order with `FOR UPDATE SKIP LOCKED`, sends each as a keyed record with `event-id` and `event-type` headers, waits for the broker ack, then sets `sent_at`.
- **Producer.** `acks=all` and `enable.idempotence=true`, so broker-side retries do not duplicate or reorder records within a partition. Keying by account id keeps one account's events on one partition.
- **Consumer.** `LedgerEventConsumer` claims the event id in `processed_messages` and applies the projection in one transaction. The projection writes are commutative upserts (`balance = balance + delta`), so an account's `AccountCreated` and its first transfer can arrive in either order.
- **Failure handling.** A failed event is retried with exponential backoff (defaults: 4 retries from 500 ms, doubling, capped at 8 s; `ledger.consumer.retry.*`). When retries are exhausted the record is published to `ledger.events.DLT` with the exception details in headers. A payload that cannot be parsed is not retried and goes straight to the DLT. The failed attempt's claim rolls back with its transaction, so a retry is never mistaken for a duplicate.
- **Topics.** `ledger.events` (3 partitions) and `ledger.events.DLT` are declared by the app (`KafkaConfig`) and created on startup. Compose runs a single-node KRaft broker; there is no ZooKeeper.

Try it with compose, then read the stream:

```bash
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 --topic ledger.events --from-beginning --property print.key=true
curl -s localhost:8080/projections/accounts/<alice-id>
```

## Testing

```bash
./mvnw -q test       # unit + WebMvc tests, no Docker; writes target/site/jacoco/index.html
./mvnw verify        # also runs the Testcontainers suite (needs Docker)
```

Unit tests cover the relay (ack, failure, ordering), event serialisation, consumer idempotency, the projection, and the retry and dead-letter configuration with mocks. The integration tests (`*IT`, tagged `integration`) start real Postgres, Kafka and Redis and run through the failsafe plugin. They cover replay and key-conflict behaviour, concurrent transfers against one account, the outbox-to-Kafka-to-projection path (including account-id keys, a redelivered event leaving the projection unchanged, and unparseable and repeatedly failing events reaching the DLT), the DB trigger rejecting an unbalanced entry, reconciliation, and rate limiting. They run in GitHub Actions (`.github/workflows/ci.yml`); the unit suite is what you run locally.

## Design decisions and trade-offs

- **Idempotency.** The key is stored with a hash of the canonical request (amount compared numerically, so `10` and `10.0000` match). The key row is inserted in the same transaction as the transfer, so a duplicate key either returns the stored response or, when two requests race, the loser's whole transaction rolls back on the primary-key violation and it replays the winner's response. A different body under the same key is a 409.
- **Optimistic locking, not row locks.** Account `@Version` detects lost updates; `OptimisticRetry` re-runs the transfer in a fresh transaction with jittered backoff, up to `ledger.transfer.max-attempts` (default 5), then returns 409. This keeps low-contention transfers lock-free, at the cost of retries on hot accounts. A pessimistic `SELECT ... FOR UPDATE` with ordered locking would behave better for a very hot account.
- **Balances.** Postings are the source of truth; the cached column makes reads and overdraft checks O(1). The reconciliation job recomputes balances from postings and reports any difference.
- **Outbox vs dual write.** Writing to the database and then calling Kafka (or the reverse) can leave one without the other if the process dies between them. The outbox turns that into a single database transaction; a relay moves rows to Kafka afterwards. The cost is latency (the relay polls, default every second), an extra table, and a relay to operate. The relay stops at the first failed row to keep order, and `SKIP LOCKED` lets several instances relay without sending the same row twice.
- **At-least-once plus an idempotent consumer.** A crash after the broker ack but before `sent_at` is committed re-sends the row, so duplicates are possible by design. Exactly-once delivery is not attempted; instead the consumer claims the event id with `INSERT ... ON CONFLICT DO NOTHING` in the same transaction as its writes, which makes the effect happen once. Ordering is per partition only: events for different accounts have no global order, which is why the projection uses commutative updates.
- **Read model.** The projection is a second copy of balances that lags the ledger; the ledger tables stay the source of truth and reconciliation still checks those. Rebuilding the view means truncating it and `processed_messages` and replaying the topic from the start, which is not automated here.
- **Dead letters.** The DLT keeps failures from blocking a partition, but nothing consumes or alerts on it yet.
- **Rate limiting.** A fixed-window counter in Redis per client address. It is simple and shared across instances, but permits up to 2x the limit around a window boundary, and it fails open if Redis is down so a cache outage cannot stop payments.
- **Money.** `BigDecimal` with scale 4 (`NUMERIC(19,4)`) and an ISO currency; no floating point anywhere. There is no FX: both accounts and the request must share one currency.
- **Scope.** Single-currency transfers between two accounts; the domain model supports more legs but the API does not expose them. No authentication.
