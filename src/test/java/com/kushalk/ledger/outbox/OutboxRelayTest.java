package com.kushalk.ledger.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

@ExtendWith(MockitoExtension.class)
class OutboxRelayTest {

    @Mock OutboxRepository outbox;
    @Mock KafkaTemplate<String, String> kafka;

    private OutboxRelay relay;

    @BeforeEach
    void setUp() {
        relay = new OutboxRelay(outbox, kafka, new SimpleMeterRegistry(), 10);
    }

    private OutboxEvent event(String payload) {
        return new OutboxEvent(UUID.randomUUID(), "agg-" + payload, "ledger.transfers", payload);
    }

    @Test
    void publishesAndMarksRowsSent() {
        OutboxEvent a = event("a");
        OutboxEvent b = event("b");
        when(outbox.lockUnsent(10)).thenReturn(List.of(a, b));
        when(kafka.send(eq("ledger.transfers"), any(), any()))
                .thenReturn(CompletableFuture.<SendResult<String, String>>completedFuture(null));

        assertThat(relay.publishPending()).isEqualTo(2);

        assertThat(a.getSentAt()).isNotNull();
        assertThat(b.getSentAt()).isNotNull();
        verify(kafka).send("ledger.transfers", "agg-a", "a");
    }

    @Test
    void stopsAtFirstFailureAndLeavesLaterRowsUnsent() {
        OutboxEvent a = event("a");
        OutboxEvent b = event("b");
        when(outbox.lockUnsent(10)).thenReturn(List.of(a, b));
        when(kafka.send(eq("ledger.transfers"), eq("agg-a"), any()))
                .thenReturn(CompletableFuture.<SendResult<String, String>>failedFuture(new RuntimeException("broker down")));

        assertThat(relay.publishPending()).isZero();

        assertThat(a.getSentAt()).isNull();
        assertThat(b.getSentAt()).isNull();
        verify(kafka, never()).send(eq("ledger.transfers"), eq("agg-b"), any());
    }

    @Test
    void keepsEarlierSuccessesWhenALaterRowFails() {
        OutboxEvent a = event("a");
        OutboxEvent b = event("b");
        when(outbox.lockUnsent(10)).thenReturn(List.of(a, b));
        when(kafka.send(eq("ledger.transfers"), eq("agg-a"), any()))
                .thenReturn(CompletableFuture.<SendResult<String, String>>completedFuture(null));
        when(kafka.send(eq("ledger.transfers"), eq("agg-b"), any()))
                .thenReturn(CompletableFuture.<SendResult<String, String>>failedFuture(new RuntimeException("boom")));

        assertThat(relay.publishPending()).isEqualTo(1);
        assertThat(a.getSentAt()).isNotNull();
        assertThat(b.getSentAt()).isNull();
    }
}
