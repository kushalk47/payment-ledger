package com.kushalk.ledger.outbox;

import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runs an action at most once per message id. The claim row and the action's own writes share a
 * transaction: if the action fails, the claim rolls back and the redelivery is processed again.
 */
@Component
public class IdempotentConsumer {

    private final ProcessedMessageRepository processed;

    public IdempotentConsumer(ProcessedMessageRepository processed) {
        this.processed = processed;
    }

    /** @return true if the action ran, false if the message was a duplicate. */
    @Transactional
    public boolean processOnce(UUID messageId, String consumer, Runnable action) {
        if (processed.claim(messageId, consumer) == 0) {
            return false;
        }
        action.run();
        return true;
    }
}
