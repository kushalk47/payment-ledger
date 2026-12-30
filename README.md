# payment-ledger

A double-entry payment ledger service. Money moves between accounts as balanced journal entries; transfers are idempotent, safe under concurrent updates, and publish events through a transactional outbox.

Java 21, Spring Boot 3.5, PostgreSQL, Kafka, Redis.

## Architecture

```mermaid
flowchart LR
    Client -->|POST /transfers<br/>Idempotency-Key| API[Transfer API]
    API -->|rate limit| Redis[(Redis)]
    API --> TS[TransferService<br/>idempotency + retry]
    TS --> TX[TransferExecutor<br/>one DB transaction]
    TX --> PG[(PostgreSQL<br/>accounts, entries, postings,<br/>idempotency_keys, outbox_events)]
    Relay[OutboxRelay<br/>scheduled] -->|read unsent, FOR UPDATE SKIP LOCKED| PG
    Relay -->|publish| Kafka[[Kafka: ledger.transfers]]
    Kafka --> Consumer[Idempotent consumer]
    Consumer -->|claim message id| PG
    Recon[Reconciliation job + CSV import] --> PG
```

One transfer commits, in a single transaction: two postings (debit and credit), both cached balance updates, an outbox row, and the idempotency record. If any part fails, none of it is visible.

## Data model

| Table | Purpose |
| --- | --- |
| `accounts` | Owner, currency, cached `balance` (credits minus debits), `version` for optimistic locking |
| `journal_entries` | One row per transfer, with a client `reference` |
| `postings` | Debit/credit legs. `amount > 0` is a CHECK; per-entry balance is a deferred constraint trigger |
| `idempotency_keys` | Key, SHA-256 of the request, stored response |
| `outbox_events` | Events awaiting publication (`sent_at IS NULL`) |
| `processed_messages` | Message ids the consumer has already handled |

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
| GET | `/reconciliation/balances` | Run the balance check now |
| GET | `/reconciliation/balances/last` | Most recent run, scheduled or manual |
| POST | `/reconciliation/settlements` | Multipart CSV `file` with header `reference,amount,currency` |

Errors are `application/problem+json`: 400 validation, 404 unknown account, 409 idempotency-key reuse or exhausted retries, 422 insufficient funds or currency mismatch, 429 rate limited (with `Retry-After`).

## Testing

```bash
./mvnw -q test       # unit + WebMvc tests, no Docker; writes target/site/jacoco/index.html
./mvnw verify        # also runs the Testcontainers suite (needs Docker)
```

The integration tests (`*IT`, tagged `integration`) start real Postgres, Kafka and Redis and run through the failsafe plugin. They cover replay and key-conflict behaviour, concurrent transfers against one account, the outbox-to-Kafka-to-consumer path, the DB trigger rejecting an unbalanced entry, reconciliation, and rate limiting. They run in GitHub Actions (`.github/workflows/ci.yml`); the unit suite is what you run locally.

## Design decisions and trade-offs

- **Idempotency.** The key is stored with a hash of the canonical request (amount compared numerically, so `10` and `10.0000` match). The key row is inserted in the same transaction as the transfer, so a duplicate key either returns the stored response or, when two requests race, the loser's whole transaction rolls back on the primary-key violation and it replays the winner's response. A different body under the same key is a 409.
- **Optimistic locking, not row locks.** Account `@Version` detects lost updates; `OptimisticRetry` re-runs the transfer in a fresh transaction with jittered backoff, up to `ledger.transfer.max-attempts` (default 5), then returns 409. This keeps low-contention transfers lock-free, at the cost of retries on hot accounts. A pessimistic `SELECT ... FOR UPDATE` with ordered locking would behave better for a very hot account.
- **Balances.** Postings are the source of truth; the cached column makes reads and overdraft checks O(1). The reconciliation job recomputes balances from postings and reports any difference.
- **Outbox.** The event is written with the business change, so there is no dual-write gap. The relay is at-least-once (a crash after the Kafka ack but before commit re-sends), so the consumer deduplicates by event id with an `INSERT ... ON CONFLICT DO NOTHING` claim in the same transaction as its work. The relay stops at the first failed row to keep order, and `SKIP LOCKED` lets several instances relay without sending the same row twice.
- **Rate limiting.** A fixed-window counter in Redis per client address. It is simple and shared across instances, but permits up to 2x the limit around a window boundary, and it fails open if Redis is down so a cache outage cannot stop payments.
- **Money.** `BigDecimal` with scale 4 (`NUMERIC(19,4)`) and an ISO currency; no floating point anywhere. There is no FX: both accounts and the request must share one currency.
- **Scope.** Single-currency transfers between two accounts; the domain model supports more legs but the API does not expose them. No authentication.
