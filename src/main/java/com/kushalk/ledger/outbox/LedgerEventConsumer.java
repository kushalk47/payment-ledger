package com.kushalk.ledger.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Builds the balance read model from the event stream. Delivery is at-least-once, so each event is
 * claimed by id in the same transaction as its projection writes. A failure rolls the claim back and
 * the container retries with backoff; after the last attempt the record goes to the dead-letter topic.
 */
@Component
@ConditionalOnProperty(name = "ledger.consumer.enabled", havingValue = "true", matchIfMissing = true)
public class LedgerEventConsumer {

    static final String CONSUMER_NAME = "balance-projection";
    private static final Logger log = LoggerFactory.getLogger(LedgerEventConsumer.class);

    private final ObjectMapper json;
    private final IdempotentConsumer idempotent;
    private final BalanceProjection projection;
    private final MeterRegistry metrics;

    public LedgerEventConsumer(ObjectMapper json, IdempotentConsumer idempotent, BalanceProjection projection,
                               MeterRegistry metrics) {
        this.json = json;
        this.idempotent = idempotent;
        this.projection = projection;
        this.metrics = metrics;
    }

    /** A payload that cannot be parsed throws JsonProcessingException, which is not retried (see KafkaConfig). */
    @KafkaListener(topics = "${ledger.outbox.topic}", autoStartup = "${ledger.consumer.enabled:true}")
    public void onMessage(String payload) throws JsonProcessingException {
        handle(json.readValue(payload, LedgerEvent.class));
    }

    boolean handle(LedgerEvent event) {
        boolean first = idempotent.processOnce(event.eventId(), CONSUMER_NAME, () -> projection.apply(event));
        if (first) {
            metrics.counter("ledger.consumer.events", "type", event.eventType()).increment();
        } else {
            log.debug("duplicate event {} ignored", event.eventId());
        }
        return first;
    }
}
