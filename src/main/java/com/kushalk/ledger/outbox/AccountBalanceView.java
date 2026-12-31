package com.kushalk.ledger.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Read model row maintained by the Kafka consumer; never written through JPA. */
@Entity
@Table(name = "account_balance_view")
public class AccountBalanceView {

    @Id
    @Column(name = "account_id")
    private UUID accountId;

    private String owner;

    @Column(nullable = false)
    private String currency;

    @Column(nullable = false)
    private BigDecimal balance;

    @Column(name = "transfer_count", nullable = false)
    private long transferCount;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AccountBalanceView() {
    }

    public UUID getAccountId() { return accountId; }
    public String getOwner() { return owner; }
    public String getCurrency() { return currency; }
    public BigDecimal getBalance() { return balance; }
    public long getTransferCount() { return transferCount; }
    public Instant getUpdatedAt() { return updatedAt; }
}
