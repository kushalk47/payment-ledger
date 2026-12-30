package com.kushalk.ledger.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.kushalk.ledger.outbox.LedgerEvent.AccountCreated;
import com.kushalk.ledger.outbox.LedgerEvent.TransferPosted;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LedgerEventJsonTest {

    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private final Instant now = Instant.parse("2026-01-02T03:04:05Z");

    @Test
    void accountCreatedRoundTripsWithTypeDiscriminator() throws Exception {
        AccountCreated event = new AccountCreated(UUID.randomUUID(), UUID.randomUUID(), "alice", "USD", false, now);

        String payload = json.writeValueAsString(event);

        assertThat(payload).contains("\"type\":\"AccountCreated\"");
        assertThat(json.readValue(payload, LedgerEvent.class)).isEqualTo(event);
    }

    @Test
    void transferPostedRoundTripsAndKeepsAmountScale() throws Exception {
        TransferPosted event = new TransferPosted(UUID.randomUUID(), UUID.randomUUID(), "ref-1", UUID.randomUUID(),
                UUID.randomUUID(), new BigDecimal("12.3400"), "USD", now);

        LedgerEvent back = json.readValue(json.writeValueAsString(event), LedgerEvent.class);

        assertThat(back).isEqualTo(event);
        assertThat(((TransferPosted) back).amount()).isEqualTo(new BigDecimal("12.3400"));
    }

    @Test
    void payloadWithoutTypeIsReadAsTransferPosted() throws Exception {
        TransferPosted event = new TransferPosted(UUID.randomUUID(), UUID.randomUUID(), "old", UUID.randomUUID(),
                UUID.randomUUID(), new BigDecimal("1"), "USD", now);
        String legacy = json.writeValueAsString(event).replace("\"type\":\"TransferPosted\",", "");

        assertThat(json.readValue(legacy, LedgerEvent.class)).isEqualTo(event);
    }

    @Test
    void messageKeysAreAccountIds() {
        UUID from = UUID.randomUUID();
        UUID entry = UUID.randomUUID();
        TransferPosted transfer = new TransferPosted(UUID.randomUUID(), entry, "r", from, UUID.randomUUID(),
                BigDecimal.ONE, "USD", now);
        UUID account = UUID.randomUUID();
        AccountCreated created = new AccountCreated(UUID.randomUUID(), account, "a", "USD", false, now);

        assertThat(transfer.partitionKey()).isEqualTo(from.toString());
        assertThat(transfer.aggregateId()).isEqualTo(entry.toString());
        assertThat(created.partitionKey()).isEqualTo(account.toString());
    }
}
