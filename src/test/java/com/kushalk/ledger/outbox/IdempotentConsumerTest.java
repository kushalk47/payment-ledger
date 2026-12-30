package com.kushalk.ledger.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class IdempotentConsumerTest {

    @Mock ProcessedMessageRepository processed;

    @Test
    void runsActionWhenMessageIsNew() {
        UUID id = UUID.randomUUID();
        when(processed.claim(id, "c")).thenReturn(1);
        AtomicInteger runs = new AtomicInteger();

        assertThat(new IdempotentConsumer(processed).processOnce(id, "c", runs::incrementAndGet)).isTrue();
        assertThat(runs).hasValue(1);
    }

    @Test
    void skipsActionForDuplicates() {
        UUID id = UUID.randomUUID();
        when(processed.claim(id, "c")).thenReturn(0);
        AtomicInteger runs = new AtomicInteger();

        assertThat(new IdempotentConsumer(processed).processOnce(id, "c", runs::incrementAndGet)).isFalse();
        assertThat(runs).hasValue(0);
    }

    @Test
    void consumerCountsAnEventOnlyOnce() throws Exception {
        UUID eventId = UUID.randomUUID();
        when(processed.claim(eventId, TransferEventConsumer.CONSUMER_NAME)).thenReturn(1, 0);
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());
        TransferEventConsumer consumer = new TransferEventConsumer(json, new IdempotentConsumer(processed), metrics);
        LedgerEvent.TransferPosted event = new LedgerEvent.TransferPosted(eventId, UUID.randomUUID(), "r", UUID.randomUUID(), UUID.randomUUID(),
                new BigDecimal("5"), "USD", Instant.now());
        String payload = json.writeValueAsString(event);

        consumer.onMessage(payload);
        consumer.onMessage(payload); // redelivery

        assertThat(metrics.counter("ledger.consumer.transfers", "currency", "USD").count()).isEqualTo(1.0);
    }
}
