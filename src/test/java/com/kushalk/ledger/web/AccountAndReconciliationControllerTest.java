package com.kushalk.ledger.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kushalk.ledger.domain.Account;
import com.kushalk.ledger.domain.DomainException;
import com.kushalk.ledger.recon.BalanceReport;
import com.kushalk.ledger.recon.ReconciliationService;
import com.kushalk.ledger.recon.SettlementReport;
import com.kushalk.ledger.service.AccountService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest({AccountController.class, ReconciliationController.class})
class AccountAndReconciliationControllerTest {

    @Autowired MockMvc mvc;
    @MockitoBean AccountService accounts;
    @MockitoBean ReconciliationService reconciliation;
    @MockitoBean RateLimiter rateLimiter;

    @Test
    void createsAccount() throws Exception {
        Account acc = new Account(UUID.randomUUID(), "alice", "USD", false);
        when(accounts.create("alice", "USD", false)).thenReturn(acc);

        mvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"owner\":\"alice\",\"currency\":\"USD\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/accounts/" + acc.getId()))
                .andExpect(jsonPath("$.balance").value(0));
    }

    @Test
    void rejectsLowercaseCurrency() throws Exception {
        mvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"owner\":\"alice\",\"currency\":\"usd\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void missingAccountIs404Problem() throws Exception {
        UUID id = UUID.randomUUID();
        when(accounts.get(id)).thenThrow(new DomainException.AccountNotFound("account " + id + " not found"));

        mvc.perform(get("/accounts/" + id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("urn:problem:ledger:account-not-found"));
    }

    @Test
    void balanceReportExposesMismatches() throws Exception {
        UUID id = UUID.randomUUID();
        when(reconciliation.reconcileBalances()).thenReturn(new BalanceReport(Instant.parse("2026-01-01T00:00:00Z"),
                List.of(new BalanceReport.Mismatch(id, new BigDecimal("5"), new BigDecimal("4"), BigDecimal.ONE))));

        mvc.perform(get("/reconciliation/balances"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mismatches[0].accountId").value(id.toString()));
    }

    @Test
    void lastReportIs204BeforeFirstRun() throws Exception {
        when(reconciliation.lastReport()).thenReturn(null);
        mvc.perform(get("/reconciliation/balances/last")).andExpect(status().isNoContent());
    }

    @Test
    void settlementUploadReturnsReport() throws Exception {
        when(reconciliation.importSettlements(any())).thenReturn(new SettlementReport(1, 1, List.of()));
        MockMultipartFile file = new MockMultipartFile("file", "s.csv", "text/csv",
                "reference,amount,currency\nr1,1,USD\n".getBytes());

        mvc.perform(multipart("/reconciliation/settlements").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matched").value(1));
    }

    @Test
    void badSettlementHeaderIs400() throws Exception {
        when(reconciliation.importSettlements(any())).thenThrow(new IllegalArgumentException("bad header"));
        MockMultipartFile file = new MockMultipartFile("file", "s.csv", "text/csv", "x".getBytes());

        mvc.perform(multipart("/reconciliation/settlements").file(file)).andExpect(status().isBadRequest());
    }
}
