package com.kushalk.ledger.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records an event in the outbox. It refuses to run outside a transaction: the whole point is
 * that the event commits or rolls back together with the business change.
 */
@Component
public class OutboxWriter {

    private final OutboxRepository outbox;
    private final ObjectMapper json;
    private final String topic;

    public OutboxWriter(OutboxRepository outbox, ObjectMapper json, @Value("${ledger.outbox.topic}") String topic) {
        this.outbox = outbox;
        this.json = json;
        this.topic = topic;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(LedgerEvent event) {
        try {
            outbox.save(new OutboxEvent(event.eventId(), event.eventType(), event.aggregateId(),
                    event.partitionKey(), topic, json.writeValueAsString(event)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot serialise " + event.eventType(), e);
        }
    }
}
