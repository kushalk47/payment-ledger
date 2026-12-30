package com.kushalk.ledger.outbox;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Publishes outbox rows to Kafka. Delivery is at-least-once: a crash between the broker ack
 * and the commit re-sends the row, which is why consumers deduplicate on the event id.
 */
@Component
@ConditionalOnProperty(name = "ledger.outbox.relay-enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository outbox;
    private final KafkaTemplate<String, String> kafka;
    private final MeterRegistry metrics;
    private final int batchSize;

    public OutboxRelay(OutboxRepository outbox, KafkaTemplate<String, String> kafka, MeterRegistry metrics,
                       @Value("${ledger.outbox.batch-size:100}") int batchSize) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.metrics = metrics;
        this.batchSize = batchSize;
        metrics.gauge("ledger.outbox.pending", outbox, OutboxRepository::countBySentAtIsNull);
    }

    @Scheduled(fixedDelayString = "${ledger.outbox.relay-delay-ms:1000}")
    @Transactional
    public int publishPending() {
        List<OutboxEvent> batch = outbox.lockUnsent(batchSize);
        int sent = 0;
        for (OutboxEvent event : batch) {
            try {
                // keyed by aggregate so all events of one entry stay ordered on a partition
                kafka.send(event.getTopic(), event.getAggregateId(), event.getPayload()).get(10, TimeUnit.SECONDS);
                event.markSent(Instant.now());
                sent++;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                log.warn("outbox publish failed for event {}, will retry next tick: {}", event.getId(), e.toString());
                metrics.counter("ledger.outbox.failures").increment();
                break; // keep ordering: do not skip past a failed row
            }
        }
        if (sent > 0) {
            metrics.counter("ledger.outbox.published").increment(sent);
        }
        return sent;
    }
}
