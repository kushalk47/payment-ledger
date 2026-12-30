package com.kushalk.ledger.web;

import com.kushalk.ledger.recon.BalanceReport;
import com.kushalk.ledger.recon.ReconciliationService;
import com.kushalk.ledger.recon.SettlementReport;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/reconciliation")
public class ReconciliationController {

    private final ReconciliationService reconciliation;

    public ReconciliationController(ReconciliationService reconciliation) {
        this.reconciliation = reconciliation;
    }

    /** Runs the balance check now and returns the result. */
    @GetMapping("/balances")
    public BalanceReport balances() {
        return reconciliation.reconcileBalances();
    }

    /** Result of the most recent run (manual or scheduled); 204 if none yet. */
    @GetMapping("/balances/last")
    public ResponseEntity<BalanceReport> last() {
        BalanceReport report = reconciliation.lastReport();
        return report == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(report);
    }

    @PostMapping("/settlements")
    public SettlementReport settlements(@RequestParam("file") MultipartFile file) throws IOException {
        return reconciliation.importSettlements(new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8));
    }
}
