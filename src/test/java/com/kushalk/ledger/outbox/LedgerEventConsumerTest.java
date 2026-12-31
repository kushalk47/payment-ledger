package com.kushalk.ledger.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.kushalk.ledger.outbox.LedgerEvent.AccountCreated;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class LedgerEventConsumerTest {

    @Mock ProcessedMessageRepository processed;
    @Mock BalanceProjection projection;

    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private LedgerEventConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new LedgerEventConsumer(json, new IdempotentConsumer(processed), projection, metrics);
    }

    private AccountCreated event(UUID eventId) {
        return new AccountCreated(eventId, UUID.randomUUID(), "alice", "USD", false, Instant.now());
    }

    @Test
    void redeliveredEventIsProjectedOnlyOnce() throws Exception {
        UUID eventId = UUID.randomUUID();
        when(processed.claim(eventId, LedgerEventConsumer.CONSUMER_NAME)).thenReturn(1, 0);
        String payload = json.writeValueAsString(event(eventId));

        consumer.onMessage(payload);
        consumer.onMessage(payload); // at-least-once redelivery

        verify(projection, times(1)).apply(any());
        assertThat(metrics.counter("ledger.consumer.events", "type", "AccountCreated").count()).isEqualTo(1.0);
    }

    @Test
    void failedProjectionPropagatesSoTheContainerCanRetry() {
        AccountCreated event = event(UUID.randomUUID());
        when(processed.claim(event.eventId(), LedgerEventConsumer.CONSUMER_NAME)).thenReturn(1);
        doThrow(new IllegalStateException("db down")).when(projection).apply(event);

        assertThatThrownBy(() -> consumer.handle(event)).isInstanceOf(IllegalStateException.class);
        assertThat(metrics.counter("ledger.consumer.events", "type", "AccountCreated").count()).isZero();
    }

    @Test
    void unparseablePayloadFailsWithJsonErrorAndTouchesNothing() {
        assertThatThrownBy(() -> consumer.onMessage("{not json")).isInstanceOf(JsonProcessingException.class);
        verify(processed, never()).claim(any(), any());
        verify(projection, never()).apply(any());
    }
}
