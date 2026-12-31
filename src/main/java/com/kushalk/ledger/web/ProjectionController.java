package com.kushalk.ledger.web;

import com.kushalk.ledger.domain.DomainException;
import com.kushalk.ledger.outbox.AccountBalanceView;
import com.kushalk.ledger.outbox.AccountBalanceViewRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Exposes the Kafka-built read model. It is eventually consistent with GET /accounts/{id}. */
@RestController
public class ProjectionController {

    public record BalanceViewResponse(UUID accountId, String owner, String currency, BigDecimal balance,
                                      long transferCount, Instant updatedAt) {
        static BalanceViewResponse from(AccountBalanceView v) {
            return new BalanceViewResponse(v.getAccountId(), v.getOwner(), v.getCurrency(), v.getBalance(),
                    v.getTransferCount(), v.getUpdatedAt());
        }
    }

    private final AccountBalanceViewRepository view;

    public ProjectionController(AccountBalanceViewRepository view) {
        this.view = view;
    }

    @GetMapping("/projections/accounts/{id}")
    public BalanceViewResponse get(@PathVariable UUID id) {
        return view.findById(id).map(BalanceViewResponse::from)
                .orElseThrow(() -> new DomainException.AccountNotFound("no projection for account " + id + " yet"));
    }
}
