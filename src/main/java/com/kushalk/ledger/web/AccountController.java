package com.kushalk.ledger.web;

import com.kushalk.ledger.domain.Account;
import com.kushalk.ledger.service.AccountService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AccountController {

    public record CreateAccountRequest(
            @NotBlank @Size(max = 120) String owner,
            @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
            boolean allowNegative) {
    }

    public record AccountResponse(UUID id, String owner, String currency, BigDecimal balance,
                                  boolean allowNegative, long version) {
        static AccountResponse from(Account a) {
            return new AccountResponse(a.getId(), a.getOwner(), a.getCurrency(), a.getBalance(),
                    a.isAllowNegative(), a.getVersion());
        }
    }

    private final AccountService accounts;

    public AccountController(AccountService accounts) {
        this.accounts = accounts;
    }

    @PostMapping("/accounts")
    public ResponseEntity<AccountResponse> create(@Valid @RequestBody CreateAccountRequest req) {
        Account created = accounts.create(req.owner(), req.currency(), req.allowNegative());
        return ResponseEntity.created(URI.create("/accounts/" + created.getId())).body(AccountResponse.from(created));
    }

    @GetMapping("/accounts/{id}")
    public AccountResponse get(@PathVariable UUID id) {
        return AccountResponse.from(accounts.get(id));
    }
}
