package com.kushalk.ledger.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kushalk.ledger.domain.DomainException;
import com.kushalk.ledger.service.TransferResponse;
import com.kushalk.ledger.service.TransferResult;
import com.kushalk.ledger.service.TransferService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(TransferController.class)
class TransferControllerTest {

    @Autowired MockMvc mvc;
    @MockitoBean TransferService transfers;
    @MockitoBean RateLimiter rateLimiter;

    private final UUID from = UUID.randomUUID();
    private final UUID to = UUID.randomUUID();
    private final TransferResponse response =
            new TransferResponse(UUID.randomUUID(), "r1", from, to, new BigDecimal("10.0000"), "USD", Instant.parse("2026-01-01T00:00:00Z"));

    private String body(String amount) {
        return """
                {"fromAccountId":"%s","toAccountId":"%s","amount":%s,"currency":"USD","reference":"r1"}
                """.formatted(from, to, amount);
    }

    @BeforeEach
    void allowRequests() {
        when(rateLimiter.tryAcquire(any())).thenReturn(RateLimiter.Decision.permit());
    }

    @Test
    void createsTransfer() throws Exception {
        when(transfers.transfer(eq("key-1"), any())).thenReturn(new TransferResult(response, false));

        mvc.perform(post("/transfers").header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON).content(body("10")))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotent-Replay"))
                .andExpect(jsonPath("$.entryId").value(response.entryId().toString()));
    }

    @Test
    void replayIsMarkedWithHeader() throws Exception {
        when(transfers.transfer(eq("key-1"), any())).thenReturn(new TransferResult(response, true));

        mvc.perform(post("/transfers").header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON).content(body("10")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replay", "true"));
    }

    @Test
    void missingIdempotencyKeyIsABadRequestProblem() throws Exception {
        mvc.perform(post("/transfers").contentType(MediaType.APPLICATION_JSON).content(body("10")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void invalidBodyListsFieldErrors() throws Exception {
        mvc.perform(post("/transfers").header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON).content(body("-5")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[0]").value(org.hamcrest.Matchers.containsString("amount")));
    }

    @Test
    void keyReuseWithDifferentBodyIs409Problem() throws Exception {
        when(transfers.transfer(any(), any())).thenThrow(new DomainException.IdempotencyConflict("different body"));

        mvc.perform(post("/transfers").header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON).content(body("10")))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:problem:ledger:idempotency-key-reuse"));
    }

    @Test
    void insufficientFundsIs422() throws Exception {
        when(transfers.transfer(any(), any())).thenThrow(new DomainException.InsufficientFunds("too low"));

        mvc.perform(post("/transfers").header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON).content(body("10")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value("too low"));
    }

    @Test
    void unknownAccountIs404() throws Exception {
        when(transfers.transfer(any(), any())).thenThrow(new DomainException.AccountNotFound("nope"));

        mvc.perform(post("/transfers").header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON).content(body("10")))
                .andExpect(status().isNotFound());
    }

    @Test
    void rateLimitedRequestGets429WithRetryAfter() throws Exception {
        when(rateLimiter.tryAcquire(any())).thenReturn(new RateLimiter.Decision(false, 17));

        mvc.perform(post("/transfers").header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON).content(body("10")))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "17"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }
}
