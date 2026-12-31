package com.kushalk.ledger.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.kushalk.ledger.web.AccountController.AccountResponse;
import com.kushalk.ledger.web.AccountController.CreateAccountRequest;
import com.kushalk.ledger.web.ProjectionController.BalanceViewResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

/** Outbox -> Kafka -> projection, against a real broker. Needs Docker (runs in CI via failsafe). */
class KafkaEventsIT extends AbstractIntegrationTest {

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;
    @Autowired KafkaTemplate<String, String> kafka;

    private AccountResponse account(String owner, boolean allowNegative) {
        return http.postForObject("/accounts", new CreateAccountRequest(owner, "USD", allowNegative), AccountResponse.class);
    }

    private void transfer(UUID from, UUID to, String amount) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Idempotency-Key", UUID.randomUUID().toString());
        String body = """
                {"fromAccountId":"%s","toAccountId":"%s","amount":%s,"currency":"USD","reference":"%s"}
                """.formatted(from, to, amount, UUID.randomUUID());
        http.exchange("/transfers", HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
    }

    private BalanceViewResponse view(UUID id) {
        return http.getForObject("/projections/accounts/" + id, BalanceViewResponse.class);
    }

    private KafkaConsumer<String, String> consumer(String topic) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props);
        consumer.subscribe(List.of(topic));
        return consumer;
    }

    private List<ConsumerRecord<String, String>> readUntil(String topic, java.util.function.Predicate<List<ConsumerRecord<String, String>>> done) {
        List<ConsumerRecord<String, String>> seen = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = consumer(topic)) {
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                consumer.poll(Duration.ofMillis(500)).forEach(seen::add);
                return done.test(seen);
            });
        }
        return seen;
    }

    @Test
    void projectionMatchesLedgerBalancesAfterTransfers() {
        UUID treasury = account("treasury", true).id();
        UUID alice = account("alice", false).id();
        UUID bob = account("bob", false).id();
        transfer(treasury, alice, "100");
        transfer(alice, bob, "30.25");

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            assertThat(view(alice).balance()).isEqualByComparingTo("69.75");
            assertThat(view(alice).owner()).isEqualTo("alice");
            assertThat(view(bob).balance()).isEqualByComparingTo("30.25");
            assertThat(view(bob).transferCount()).isEqualTo(1);
            assertThat(view(treasury).balance()).isEqualByComparingTo("-100");
        });
        assertThat(http.getForObject("/accounts/" + alice, AccountResponse.class).balance())
                .isEqualByComparingTo(view(alice).balance());
    }

    @Test
    void eventsAreKeyedByAccountId() {
        AccountResponse acc = account("keyed", false);

        List<ConsumerRecord<String, String>> records = readUntil("ledger.events",
                seen -> seen.stream().anyMatch(r -> acc.id().toString().equals(r.key())));

        ConsumerRecord<String, String> record = records.stream()
                .filter(r -> acc.id().toString().equals(r.key())).findFirst().orElseThrow();
        assertThat(record.value()).contains("\"type\":\"AccountCreated\"");
        assertThat(new String(record.headers().lastHeader("event-type").value())).isEqualTo("AccountCreated");
    }

    @Test
    void redeliveredEventDoesNotChangeTheProjection() {
        UUID treasury = account("treasury", true).id();
        UUID alice = account("alice", false).id();
        transfer(treasury, alice, "10");
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(view(alice).transferCount()).isEqualTo(1));
        String payload = jdbc.queryForObject(
                "SELECT payload FROM outbox_events WHERE event_type = 'TransferPosted' AND message_key = ?",
                String.class, treasury.toString());

        // replay the same event, then a fresh marker with the same key: one partition, so the marker
        // is handled after the duplicate
        kafka.send("ledger.events", treasury.toString(), payload);
        UUID markerAccount = UUID.randomUUID();
        kafka.send("ledger.events", treasury.toString(), """
                {"type":"AccountCreated","eventId":"%s","accountId":"%s","owner":"marker","currency":"USD",
                 "allowNegative":false,"occurredAt":"2026-01-01T00:00:00Z"}
                """.formatted(UUID.randomUUID(), markerAccount));

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(view(markerAccount).owner()).isEqualTo("marker"));
        assertThat(view(alice).balance()).isEqualByComparingTo("10");
        assertThat(view(alice).transferCount()).isEqualTo(1);
    }

    @Test
    void unparseablePayloadGoesStraightToTheDeadLetterTopic() {
        String key = "poison-" + UUID.randomUUID();
        kafka.send("ledger.events", key, "{not json");

        List<ConsumerRecord<String, String>> dead = readUntil("ledger.events.DLT",
                seen -> seen.stream().anyMatch(r -> key.equals(r.key())));

        ConsumerRecord<String, String> record = dead.stream().filter(r -> key.equals(r.key())).findFirst().orElseThrow();
        assertThat(record.value()).isEqualTo("{not json");
        assertThat(record.headers().lastHeader("kafka_dlt-exception-fqcn")).isNotNull();
    }

    @Test
    void eventThatKeepsFailingIsRetriedThenDeadLettered() {
        String key = "failing-" + UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        // owner longer than VARCHAR(120): valid JSON, but the projection insert fails every time
        kafka.send("ledger.events", key, """
                {"type":"AccountCreated","eventId":"%s","accountId":"%s","owner":"%s","currency":"USD",
                 "allowNegative":false,"occurredAt":"2026-01-01T00:00:00Z"}
                """.formatted(eventId, accountId, "x".repeat(200)));

        List<ConsumerRecord<String, String>> dead = readUntil("ledger.events.DLT",
                seen -> seen.stream().anyMatch(r -> key.equals(r.key())));

        assertThat(dead).anyMatch(r -> key.equals(r.key()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_balance_view WHERE account_id = ?::uuid",
                Long.class, accountId.toString())).isZero();
        // the claim rolled back with the failed attempts, so nothing is marked processed
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_messages WHERE message_id = ?::uuid",
                Long.class, eventId.toString())).isZero();
    }
}
