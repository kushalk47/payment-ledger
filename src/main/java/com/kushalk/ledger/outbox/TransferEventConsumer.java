package com.kushalk.ledger.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Example downstream consumer: counts settled transfers once per event, however often Kafka redelivers. */
@Component
@ConditionalOnProperty(name = "ledger.consumer.enabled", havingValue = "true", matchIfMissing = true)
public class TransferEventConsumer {

    static final String CONSUMER_NAME = "transfer-metrics";
    private static final Logger log = LoggerFactory.getLogger(TransferEventConsumer.class);

    private final ObjectMapper json;
    private final IdempotentConsumer idempotent;
    private final MeterRegistry metrics;

    public TransferEventConsumer(ObjectMapper json, IdempotentConsumer idempotent, MeterRegistry metrics) {
        this.json = json;
        this.idempotent = idempotent;
        this.metrics = metrics;
    }

    @KafkaListener(topics = "${ledger.outbox.topic}", autoStartup = "${ledger.consumer.enabled:true}")
    public void onMessage(String payload) throws JsonProcessingException {
        handle(json.readValue(payload, LedgerEvent.TransferPosted.class));
    }

    boolean handle(LedgerEvent.TransferPosted event) {
        boolean first = idempotent.processOnce(event.eventId(), CONSUMER_NAME, () -> {
            metrics.counter("ledger.consumer.transfers", "currency", event.currency()).increment();
            log.info("transfer {} of {} {} processed", event.entryId(), event.amount(), event.currency());
        });
        if (!first) {
            log.debug("duplicate event {} ignored", event.eventId());
        }
        return first;
    }
}
