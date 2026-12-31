package com.kushalk.ledger.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.kushalk.ledger.recon.BalanceReport;
import com.kushalk.ledger.recon.SettlementReport;
import com.kushalk.ledger.web.AccountController.AccountResponse;
import com.kushalk.ledger.web.AccountController.CreateAccountRequest;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

class TransferFlowIT extends AbstractIntegrationTest {

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;
    @Autowired MeterRegistry metrics;

    private AccountResponse account(String owner, boolean allowNegative) {
        return http.postForObject("/accounts", new CreateAccountRequest(owner, "USD", allowNegative), AccountResponse.class);
    }

    private BigDecimal balance(UUID id) {
        return http.getForObject("/accounts/" + id, AccountResponse.class).balance();
    }

    private ResponseEntity<Map> transfer(String key, UUID from, UUID to, String amount, String ref) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Idempotency-Key", key);
        String body = """
                {"fromAccountId":"%s","toAccountId":"%s","amount":%s,"currency":"USD","reference":"%s"}
                """.formatted(from, to, amount, ref);
        return http.exchange("/transfers", HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
    }

    private UUID funded(String owner, String amount) {
        AccountResponse treasury = account("treasury-" + UUID.randomUUID(), true);
        AccountResponse acc = account(owner, false);
        assertThat(transfer(UUID.randomUUID().toString(), treasury.id(), acc.id(), amount, "fund-" + UUID.randomUUID())
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return acc.id();
    }

    @Test
    void transferMovesMoneyAndReplayReturnsOriginalResponse() {
        UUID alice = funded("alice", "100");
        UUID bob = account("bob", false).id();
        String key = UUID.randomUUID().toString();

        ResponseEntity<Map> first = transfer(key, alice, bob, "40", "t-1");
        ResponseEntity<Map> replay = transfer(key, alice, bob, "40", "t-1");

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(replay.getHeaders().getFirst("Idempotent-Replay")).isEqualTo("true");
        assertThat(replay.getBody().get("entryId")).isEqualTo(first.getBody().get("entryId"));
        assertThat(balance(alice)).isEqualByComparingTo("60");
        assertThat(balance(bob)).isEqualByComparingTo("40");
    }

    @Test
    void sameKeyWithDifferentBodyIsRejectedAndMovesNothing() {
        UUID alice = funded("alice", "100");
        UUID bob = account("bob", false).id();
        String key = UUID.randomUUID().toString();
        transfer(key, alice, bob, "10", "t-2");

        ResponseEntity<Map> conflict = transfer(key, alice, bob, "20", "t-2");

        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(balance(bob)).isEqualByComparingTo("10");
    }

    @Test
    void overdraftIsRejectedWith422() {
        UUID alice = funded("alice", "5");
        UUID bob = account("bob", false).id();
        assertThat(transfer(UUID.randomUUID().toString(), alice, bob, "6", "t-3").getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(balance(alice)).isEqualByComparingTo("5");
    }

    @Test
    void concurrentTransfersOnOneAccountNeverLoseUpdates() throws Exception {
        UUID source = funded("source", "1000");
        UUID sink = account("sink", false).id();
        int n = 20;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        List<Future<ResponseEntity<Map>>> results = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String ref = "c-" + i;
            results.add(pool.submit(() -> transfer(UUID.randomUUID().toString(), source, sink, "10", ref)));
        }
        long created = 0;
        for (Future<ResponseEntity<Map>> f : results) {
            HttpStatus s = HttpStatus.valueOf(f.get().getStatusCode().value());
            assertThat(s).isIn(HttpStatus.CREATED, HttpStatus.CONFLICT); // 409 only if retries ran out
            if (s == HttpStatus.CREATED) {
                created++;
            }
        }
        pool.shutdown();

        assertThat(balance(sink)).isEqualByComparingTo(BigDecimal.valueOf(created * 10));
        assertThat(balance(source)).isEqualByComparingTo(BigDecimal.valueOf(1000 - created * 10));
        assertThat(created).isGreaterThan(0);
    }

    @Test
    void outboxRowsAreRelayedToKafkaAndConsumedOnce() {
        UUID alice = funded("alice", "50");
        UUID bob = account("bob", false).id();
        transfer(UUID.randomUUID().toString(), alice, bob, "5", "t-outbox");

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE sent_at IS NULL", Long.class)).isZero();
            // every relayed row has been consumed (other tests may add extra processed ids)
            assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events o WHERE NOT EXISTS "
                    + "(SELECT 1 FROM processed_messages p WHERE p.message_id = o.id)", Long.class)).isZero();
        });
    }

    @Test
    void databaseRejectsUnbalancedPostings() {
        UUID a = account("a", true).id();
        UUID entry = UUID.randomUUID();
        assertThatThrownBy(() -> jdbc.execute((java.sql.Connection c) -> {
            c.setAutoCommit(false);
            try (var st = c.createStatement()) {
                st.execute("INSERT INTO journal_entries (id, reference, currency) VALUES ('" + entry + "', 'bad', 'USD')");
                st.execute("INSERT INTO postings (id, entry_id, account_id, direction, amount, currency) VALUES ('"
                        + UUID.randomUUID() + "', '" + entry + "', '" + a + "', 'DEBIT', 10, 'USD')");
                c.commit();
            } catch (java.sql.SQLException e) {
                c.rollback();
                throw e;
            }
            return null;
        })).hasMessageContaining("unbalanced");
    }

    @Test
    void reconciliationDetectsTamperedBalanceAndSettlementDiscrepancies() {
        UUID alice = funded("alice", "100");
        UUID bob = account("bob", false).id();
        transfer(UUID.randomUUID().toString(), alice, bob, "25", "settle-me");

        BalanceReport clean = http.getForObject("/reconciliation/balances", BalanceReport.class);
        assertThat(clean.mismatches()).noneMatch(m -> m.accountId().equals(alice) || m.accountId().equals(bob));

        jdbc.update("UPDATE accounts SET balance = balance + 7 WHERE id = ?", bob);
        BalanceReport dirty = http.getForObject("/reconciliation/balances", BalanceReport.class);
        assertThat(dirty.mismatches()).anySatisfy(m -> {
            assertThat(m.accountId()).isEqualTo(bob);
            assertThat(m.difference()).isEqualByComparingTo("7");
        });
        jdbc.update("UPDATE accounts SET balance = balance - 7 WHERE id = ?", bob);

        String csv = "reference,amount,currency\nsettle-me,25.00,USD\nunknown-ref,1,USD\n";
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(csv.getBytes()) {
            @Override public String getFilename() { return "settlement.csv"; }
        });
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        SettlementReport report = http.postForObject("/reconciliation/settlements", new HttpEntity<>(form, headers),
                SettlementReport.class);
        assertThat(report.matched()).isEqualTo(1);
        assertThat(report.discrepancies()).singleElement()
                .satisfies(d -> assertThat(d.type()).isEqualTo(SettlementReport.Type.MISSING_INTERNAL));
    }

    @Test
    void prometheusEndpointExposesLedgerMetrics() {
        funded("metrics", "1");
        String scrape = http.getForObject("/actuator/prometheus", String.class);
        assertThat(scrape).contains("ledger_transfers_total");
    }
}
