package com.kushalk.ledger.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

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
}
