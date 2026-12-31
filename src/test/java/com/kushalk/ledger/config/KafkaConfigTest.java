package com.kushalk.ledger.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.util.backoff.BackOffExecution;

class KafkaConfigTest {

    @Test
    @SuppressWarnings("unchecked")
    void backoffGrowsExponentiallyThenStops() {
        BackOffExecution exec = KafkaConfig.backOff(4, 500, 2.0, 8000).start();

        assertThat(exec.nextBackOff()).isEqualTo(500);
        assertThat(exec.nextBackOff()).isEqualTo(1000);
        assertThat(exec.nextBackOff()).isEqualTo(2000);
        assertThat(exec.nextBackOff()).isEqualTo(4000);
        assertThat(exec.nextBackOff()).isEqualTo(BackOffExecution.STOP);
    }

    @Test
    void backoffIsCappedAtTheMaxInterval() {
        BackOffExecution exec = KafkaConfig.backOff(6, 1000, 4.0, 3000).start();

        exec.nextBackOff();
        assertThat(exec.nextBackOff()).isEqualTo(3000);
        assertThat(exec.nextBackOff()).isEqualTo(3000);
    }

    @Test
    @SuppressWarnings("unchecked")
    void exhaustedRecordsAreSentToTheDeadLetterTopicWithTheOriginalKeyAndPayload() {
        KafkaOperations<String, String> ops = mock(KafkaOperations.class);
        when(ops.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(null));
        ConsumerRecord<String, String> failed = new ConsumerRecord<>("ledger.events", 2, 7L, "acct-1", "{\"x\":1}");

        KafkaConfig.recoverer(ops, "ledger.events.DLT").accept(failed, new IllegalStateException("boom"));

        ArgumentCaptor<ProducerRecord<String, String>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(ops).send(sent.capture());
        assertThat(sent.getValue().topic()).isEqualTo("ledger.events.DLT");
        assertThat(sent.getValue().partition()).isNull();
        assertThat(sent.getValue().key()).isEqualTo("acct-1");
        assertThat(sent.getValue().value()).isEqualTo("{\"x\":1}");
        assertThat(sent.getValue().headers().lastHeader("kafka_dlt-exception-message")).isNotNull();
    }
}
