package com.kushalk.ledger.recon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.when;

import com.kushalk.ledger.repo.BalanceDrift;
import com.kushalk.ledger.repo.EntryTotal;
import com.kushalk.ledger.repo.JournalEntryRepository;
import com.kushalk.ledger.repo.PostingRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ReconciliationServiceTest {

    @Mock PostingRepository postings;
    @Mock JournalEntryRepository entries;

    private ReconciliationService service;

    @BeforeEach
    void setUp() {
        service = new ReconciliationService(postings, entries, new SimpleMeterRegistry());
    }

    private static BalanceDrift drift(UUID id, String cached, String derived) {
        return new BalanceDrift() {
            public UUID getAccountId() { return id; }
            public BigDecimal getCachedBalance() { return new BigDecimal(cached); }
            public BigDecimal getDerivedBalance() { return new BigDecimal(derived); }
        };
    }

    @Test
    void cleanWhenNoDrift() {
        when(postings.findBalanceDrift()).thenReturn(List.of());
        assertThat(service.reconcileBalances().clean()).isTrue();
        assertThat(service.lastReport()).isNotNull();
    }

    @Test
    void reportsDriftWithDifference() {
        UUID id = UUID.randomUUID();
        when(postings.findBalanceDrift()).thenReturn(List.of(drift(id, "105.00", "100.00")));

        BalanceReport report = service.reconcileBalances();

        assertThat(report.clean()).isFalse();
        assertThat(report.mismatches()).singleElement().satisfies(m -> {
            assertThat(m.accountId()).isEqualTo(id);
            assertThat(m.difference()).isEqualByComparingTo("5");
        });
    }

    @Test
    void settlementMatchesAndFlagsEveryDiscrepancyKind() throws Exception {
        when(entries.totalsByReference(anyCollection())).thenReturn(List.of(
                new EntryTotal("ok-1", "USD", new BigDecimal("10.0000")),
                new EntryTotal("amt-2", "USD", new BigDecimal("20.0000")),
                new EntryTotal("cur-3", "EUR", new BigDecimal("30.0000"))));
        String csv = """
                reference,amount,currency
                ok-1,10.00,USD
                amt-2,21.00,USD
                cur-3,30,USD
                ghost-4,5,USD
                ok-1,10,USD
                bad-5,abc,USD
                short-row
                """;

        SettlementReport report = service.importSettlements(new StringReader(csv));

        assertThat(report.matched()).isEqualTo(1);
        assertThat(report.discrepancies()).extracting(SettlementReport.Discrepancy::type)
                .containsExactlyInAnyOrder(
                        SettlementReport.Type.AMOUNT_MISMATCH,
                        SettlementReport.Type.CURRENCY_MISMATCH,
                        SettlementReport.Type.MISSING_INTERNAL,
                        SettlementReport.Type.DUPLICATE_IN_FILE,
                        SettlementReport.Type.INVALID_ROW,
                        SettlementReport.Type.INVALID_ROW);
        assertThat(report.rows()).isEqualTo(7);
    }

    @Test
    void settlementRequiresHeader() {
        assertThatThrownBy(() -> service.importSettlements(new StringReader("a,b\n1,2\n")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
