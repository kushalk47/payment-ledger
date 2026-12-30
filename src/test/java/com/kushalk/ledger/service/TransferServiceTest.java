package com.kushalk.ledger.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.kushalk.ledger.domain.DomainException;
import com.kushalk.ledger.repo.IdempotencyKey;
import com.kushalk.ledger.repo.IdempotencyKeyRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;

@ExtendWith(MockitoExtension.class)
class TransferServiceTest {

    @Mock TransferExecutor executor;
    @Mock IdempotencyKeyRepository keys;

    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private TransferService service;

    private final UUID from = UUID.randomUUID();
    private final UUID to = UUID.randomUUID();
    private final TransferRequest request = new TransferRequest(from, to, new BigDecimal("10.50"), "USD", "inv-1", null);
    private final TransferResponse response =
            new TransferResponse(UUID.randomUUID(), "inv-1", from, to, new BigDecimal("10.5000"), "USD", Instant.parse("2026-01-01T00:00:00Z"));

    @BeforeEach
    void setUp() {
        service = new TransferService(executor, keys, json, new OptimisticRetry(3, ms -> { }), metrics);
    }

    private IdempotencyKey stored(TransferRequest forRequest) throws Exception {
        return new IdempotencyKey("k1", TransferService.hash(forRequest), 201, json.writeValueAsString(response));
    }

    @Test
    void firstRequestIsExecuted() {
        when(keys.findById("k1")).thenReturn(Optional.empty());
        when(executor.execute(eq("k1"), any(), eq(request))).thenReturn(response);

        TransferResult result = service.transfer("k1", request);

        assertThat(result.replayed()).isFalse();
        assertThat(result.response()).isEqualTo(response);
    }

    @Test
    void sameKeyAndBodyReplaysStoredResponseWithoutExecuting() throws Exception {
        when(keys.findById("k1")).thenReturn(Optional.of(stored(request)));

        TransferResult result = service.transfer("k1", request);

        assertThat(result.replayed()).isTrue();
        assertThat(result.response()).isEqualTo(response);
        verify(executor, never()).execute(any(), any(), any());
    }

    @Test
    void sameKeyDifferentBodyIsAConflict() throws Exception {
        when(keys.findById("k1")).thenReturn(Optional.of(stored(request)));
        TransferRequest other = new TransferRequest(from, to, new BigDecimal("99"), "USD", "inv-1", null);

        assertThatThrownBy(() -> service.transfer("k1", other)).isInstanceOf(DomainException.IdempotencyConflict.class);
        verify(executor, never()).execute(any(), any(), any());
    }

    @Test
    void amountsWithDifferentScaleHashTheSame() {
        TransferRequest a = new TransferRequest(from, to, new BigDecimal("10.5"), "USD", null, null);
        TransferRequest b = new TransferRequest(from, to, new BigDecimal("10.5000"), "USD", null, null);
        assertThat(TransferService.hash(a)).isEqualTo(TransferService.hash(b));
    }

    @Test
    void losingARaceOnTheKeyReturnsTheWinnersResponse() throws Exception {
        when(keys.findById("k1")).thenReturn(Optional.empty(), Optional.of(stored(request)));
        when(executor.execute(eq("k1"), any(), eq(request))).thenThrow(new DataIntegrityViolationException("dup key"));

        TransferResult result = service.transfer("k1", request);

        assertThat(result.replayed()).isTrue();
        assertThat(result.response()).isEqualTo(response);
    }

    @Test
    void integrityViolationWithoutStoredKeyIsRethrown() {
        when(keys.findById("k1")).thenReturn(Optional.empty());
        when(executor.execute(any(), any(), any())).thenThrow(new DataIntegrityViolationException("check failed"));

        assertThatThrownBy(() -> service.transfer("k1", request)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void optimisticConflictIsRetriedWithFreshAttempt() {
        when(keys.findById("k1")).thenReturn(Optional.empty());
        when(executor.execute(eq("k1"), any(), eq(request)))
                .thenThrow(new OptimisticLockingFailureException("stale"))
                .thenReturn(response);

        assertThat(service.transfer("k1", request).response()).isEqualTo(response);
        verify(executor, times(2)).execute(eq("k1"), any(), eq(request));
    }

    @Test
    void persistentConflictSurfacesAsConcurrentUpdate() {
        when(keys.findById("k1")).thenReturn(Optional.empty());
        when(executor.execute(any(), any(), any())).thenThrow(new OptimisticLockingFailureException("stale"));

        assertThatThrownBy(() -> service.transfer("k1", request)).isInstanceOf(DomainException.ConcurrentUpdate.class);
        verify(executor, times(3)).execute(any(), any(), any());
    }

    @Test
    void domainRejectionsAreCountedAndPropagated() {
        when(keys.findById("k1")).thenReturn(Optional.empty());
        when(executor.execute(any(), any(), any())).thenThrow(new DomainException.InsufficientFunds("low"));

        assertThatThrownBy(() -> service.transfer("k1", request)).isInstanceOf(DomainException.InsufficientFunds.class);
        assertThat(metrics.counter("ledger.transfers", "outcome", "rejected").count()).isEqualTo(1.0);
    }
}
