package com.kushalk.ledger.outbox;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProcessedMessageRepository extends JpaRepository<ProcessedMessage, UUID> {

    /** Returns 1 if this consumer claimed the message, 0 if it was already processed. */
    @Modifying
    @Query(value = """
            INSERT INTO processed_messages (message_id, consumer) VALUES (:id, :consumer)
            ON CONFLICT (message_id) DO NOTHING
            """, nativeQuery = true)
    int claim(@Param("id") UUID id, @Param("consumer") String consumer);
}
