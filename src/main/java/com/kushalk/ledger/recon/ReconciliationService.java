package com.kushalk.ledger.recon;

import com.kushalk.ledger.repo.EntryTotal;
import com.kushalk.ledger.repo.JournalEntryRepository;
import com.kushalk.ledger.repo.PostingRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);

    private final PostingRepository postings;
    private final JournalEntryRepository entries;
    private final AtomicReference<BalanceReport> last = new AtomicReference<>();
    private final AtomicInteger mismatchGauge = new AtomicInteger();

    public ReconciliationService(PostingRepository postings, JournalEntryRepository entries, MeterRegistry metrics) {
        this.postings = postings;
        this.entries = entries;
        metrics.gauge("ledger.reconciliation.mismatches", mismatchGauge);
    }

    /** Compares each cached balance with credits minus debits recomputed from postings. */
    @Transactional(readOnly = true)
    public BalanceReport reconcileBalances() {
        List<BalanceReport.Mismatch> mismatches = postings.findBalanceDrift().stream()
                .map(d -> new BalanceReport.Mismatch(d.getAccountId(), d.getCachedBalance(), d.getDerivedBalance(),
                        d.getCachedBalance().subtract(d.getDerivedBalance())))
                .toList();
        BalanceReport report = new BalanceReport(Instant.now(), mismatches);
        last.set(report);
        mismatchGauge.set(mismatches.size());
        if (report.clean()) {
            log.info("reconciliation: all cached balances match postings");
        } else {
            mismatches.forEach(m -> log.warn("reconciliation mismatch: account={} cached={} derived={} diff={}",
                    m.accountId(), m.cachedBalance(), m.derivedBalance(), m.difference()));
        }
        return report;
    }

    public BalanceReport lastReport() {
        return last.get();
    }

    @Scheduled(cron = "${ledger.reconciliation.cron}")
    void scheduledRun() {
        reconcileBalances();
    }

    /**
     * Matches an external settlement file (header: reference,amount,currency) against journal
     * entries by reference, comparing the amount debited by each entry.
     */
    @Transactional(readOnly = true)
    public SettlementReport importSettlements(Reader csv) throws IOException {
        List<SettlementReport.Discrepancy> out = new ArrayList<>();
        record Row(int line, String reference, BigDecimal amount, String currency) { }
        List<Row> rows = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        try (BufferedReader reader = new BufferedReader(csv)) {
            String header = reader.readLine();
            if (header == null || !header.trim().toLowerCase().replace(" ", "").equals("reference,amount,currency")) {
                throw new IllegalArgumentException("settlement file must start with header: reference,amount,currency");
            }
            String line;
            int n = 1;
            while ((line = reader.readLine()) != null) {
                n++;
                if (line.isBlank()) {
                    continue;
                }
                String[] parts = line.split(",", -1);
                if (parts.length != 3 || parts[0].isBlank()) {
                    out.add(new SettlementReport.Discrepancy(n, null, SettlementReport.Type.INVALID_ROW, null, null,
                            "expected 3 columns: " + line));
                    continue;
                }
                try {
                    Row row = new Row(n, parts[0].trim(), new BigDecimal(parts[1].trim()), parts[2].trim().toUpperCase());
                    if (!seen.add(row.reference())) {
                        out.add(new SettlementReport.Discrepancy(n, row.reference(),
                                SettlementReport.Type.DUPLICATE_IN_FILE, row.amount(), null, "reference repeated in file"));
                    } else {
                        rows.add(row);
                    }
                } catch (NumberFormatException e) {
                    out.add(new SettlementReport.Discrepancy(n, parts[0].trim(), SettlementReport.Type.INVALID_ROW,
                            null, null, "amount is not a number: " + parts[1]));
                }
            }
        }

        Map<String, EntryTotal> internal = new HashMap<>();
        if (!rows.isEmpty()) {
            entries.totalsByReference(rows.stream().map(Row::reference).toList())
                    .forEach(t -> internal.put(t.reference(), t));
        }
        int matched = 0;
        for (Row row : rows) {
            EntryTotal total = internal.get(row.reference());
            if (total == null) {
                out.add(new SettlementReport.Discrepancy(row.line(), row.reference(),
                        SettlementReport.Type.MISSING_INTERNAL, row.amount(), null, "no journal entry with this reference"));
            } else if (!total.currency().equals(row.currency())) {
                out.add(new SettlementReport.Discrepancy(row.line(), row.reference(),
                        SettlementReport.Type.CURRENCY_MISMATCH, row.amount(), total.total(),
                        "external " + row.currency() + " vs internal " + total.currency()));
            } else if (total.total().compareTo(row.amount()) != 0) {
                out.add(new SettlementReport.Discrepancy(row.line(), row.reference(),
                        SettlementReport.Type.AMOUNT_MISMATCH, row.amount(), total.total(), "amounts differ"));
            } else {
                matched++;
            }
        }
        out.forEach(d -> log.warn("settlement discrepancy: line={} ref={} type={} external={} internal={} {}",
                d.line(), d.reference(), d.type(), d.external(), d.internal(), d.detail()));
        return new SettlementReport(rows.size() + (int) out.stream()
                .filter(d -> d.type() == SettlementReport.Type.INVALID_ROW
                        || d.type() == SettlementReport.Type.DUPLICATE_IN_FILE).count(), matched, out);
    }
}
