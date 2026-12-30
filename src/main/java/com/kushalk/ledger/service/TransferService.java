package com.kushalk.ledger.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kushalk.ledger.domain.DomainException;
import com.kushalk.ledger.repo.IdempotencyKey;
import com.kushalk.ledger.repo.IdempotencyKeyRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Entry point for transfers. Not transactional itself: it checks the idempotency record,
 * delegates one transactional attempt at a time to {@link TransferExecutor}, and retries
 * on optimistic-lock conflicts.
 */
@Service
public class TransferService {

    private final TransferExecutor executor;
    private final IdempotencyKeyRepository idempotencyKeys;
    private final ObjectMapper json;
    private final OptimisticRetry retry;
    private final MeterRegistry metrics;

    public TransferService(TransferExecutor executor, IdempotencyKeyRepository idempotencyKeys, ObjectMapper json,
                           OptimisticRetry retry, MeterRegistry metrics) {
        this.executor = executor;
        this.idempotencyKeys = idempotencyKeys;
        this.json = json;
        this.retry = retry;
        this.metrics = metrics;
    }

    public TransferResult transfer(String idempotencyKey, TransferRequest request) {
        String hash = hash(request);

        Optional<TransferResult> replay = replay(idempotencyKey, hash);
        if (replay.isPresent()) {
            count("replayed");
            return replay.get();
        }
        try {
            TransferResponse response = retry.run(() -> executor.execute(idempotencyKey, hash, request));
            count("created");
            return new TransferResult(response, false);
        } catch (DataIntegrityViolationException e) {
            // A concurrent request with the same key committed first; its stored response wins.
            Optional<TransferResult> winner = replay(idempotencyKey, hash);
            if (winner.isPresent()) {
                count("replayed");
                return winner.get();
            }
            count("failed");
            throw e;
        } catch (RuntimeException e) {
            count(e instanceof DomainException ? "rejected" : "failed");
            throw e;
        }
    }

    private Optional<TransferResult> replay(String key, String hash) {
        return idempotencyKeys.findById(key).map(stored -> {
            if (!stored.getRequestHash().equals(hash)) {
                count("key_conflict");
                throw new DomainException.IdempotencyConflict(
                        "Idempotency-Key was already used with a different request body");
            }
            return new TransferResult(read(stored), true);
        });
    }

    private TransferResponse read(IdempotencyKey stored) {
        try {
            return json.readValue(stored.getResponseBody(), TransferResponse.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("stored idempotent response is unreadable", e);
        }
    }

    /** Canonical form so that 10 and 10.0000 hash the same, and field order is irrelevant. */
    static String hash(TransferRequest r) {
        String canonical = String.join("|",
                r.fromAccountId().toString(),
                r.toAccountId().toString(),
                r.amount().stripTrailingZeros().toPlainString(),
                r.currency(),
                r.reference() == null ? "" : r.reference(),
                r.description() == null ? "" : r.description());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void count(String outcome) {
        metrics.counter("ledger.transfers", "outcome", outcome).increment();
    }
}
