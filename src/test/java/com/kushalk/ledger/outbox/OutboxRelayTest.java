package com.kushalk.ledger.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatcher;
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

    private static ArgumentMatcher<ProducerRecord<String, String>> keyed(String key) {
        return r -> r != null && key.equals(r.key());
    }

    private OutboxEvent event(String payload) {
        return new OutboxEvent(UUID.randomUUID(), "TransferPosted", "entry-" + payload, "agg-" + payload, "ledger.events", payload);
    }

    @Test
    void publishesAndMarksRowsSent() {
        OutboxEvent a = event("a");
        OutboxEvent b = event("b");
        when(outbox.lockUnsent(10)).thenReturn(List.of(a, b));
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.<SendResult<String, String>>completedFuture(null));

        assertThat(relay.publishPending()).isEqualTo(2);

        assertThat(a.getSentAt()).isNotNull();
        assertThat(b.getSentAt()).isNotNull();
        ArgumentCaptor<ProducerRecord<String, String>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafka, times(2)).send(sent.capture());
        ProducerRecord<String, String> first = sent.getAllValues().get(0);
        assertThat(first.topic()).isEqualTo("ledger.events");
        assertThat(first.key()).isEqualTo("agg-a");
        assertThat(first.value()).isEqualTo("a");
        assertThat(new String(first.headers().lastHeader("event-id").value(), UTF_8)).isEqualTo(a.getId().toString());
        assertThat(new String(first.headers().lastHeader("event-type").value(), UTF_8)).isEqualTo("TransferPosted");
    }

    @Test
    void stopsAtFirstFailureAndLeavesLaterRowsUnsent() {
        OutboxEvent a = event("a");
        OutboxEvent b = event("b");
        when(outbox.lockUnsent(10)).thenReturn(List.of(a, b));
        when(kafka.send(argThat(keyed("agg-a"))))
                .thenReturn(CompletableFuture.<SendResult<String, String>>failedFuture(new RuntimeException("broker down")));

        assertThat(relay.publishPending()).isZero();

        assertThat(a.getSentAt()).isNull();
        assertThat(b.getSentAt()).isNull();
        verify(kafka, never()).send(argThat(keyed("agg-b")));
    }

    @Test
    void keepsEarlierSuccessesWhenALaterRowFails() {
        OutboxEvent a = event("a");
        OutboxEvent b = event("b");
        when(outbox.lockUnsent(10)).thenReturn(List.of(a, b));
        when(kafka.send(argThat(keyed("agg-a"))))
                .thenReturn(CompletableFuture.<SendResult<String, String>>completedFuture(null));
        when(kafka.send(argThat(keyed("agg-b"))))
                .thenReturn(CompletableFuture.<SendResult<String, String>>failedFuture(new RuntimeException("boom")));

        assertThat(relay.publishPending()).isEqualTo(1);
        assertThat(a.getSentAt()).isNotNull();
        assertThat(b.getSentAt()).isNull();
    }
}
