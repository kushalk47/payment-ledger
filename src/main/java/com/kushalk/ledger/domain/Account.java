package com.kushalk.ledger.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * A ledger account. {@code balance} is a cached value equal to credits minus debits over
 * all postings; it is updated in the same transaction as the postings and guarded by
 * optimistic locking so concurrent transfers cannot overwrite each other.
 */
@Entity
@Table(name = "accounts")
public class Account {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String owner;

    @Column(nullable = false, length = 3, columnDefinition = "char(3)")
    private String currency;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal balance = BigDecimal.ZERO.setScale(Money.SCALE);

    @Column(name = "allow_negative", nullable = false)
    private boolean allowNegative;

    @Version
    private long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected Account() {
    }

    public Account(UUID id, String owner, String currency, boolean allowNegative) {
        this.id = id;
        this.owner = owner;
        this.currency = new Money(BigDecimal.ZERO, currency).currency();
        this.allowNegative = allowNegative;
    }

    /** Applies a posting to the cached balance, enforcing currency and overdraft rules. */
    public void apply(Direction direction, Money money) {
        if (!currency.equals(money.currency())) {
            throw new DomainException.CurrencyMismatch(
                    "account " + id + " holds " + currency + " but posting is in " + money.currency());
        }
        BigDecimal next = direction == Direction.CREDIT
                ? balance.add(money.amount())
                : balance.subtract(money.amount());
        if (next.signum() < 0 && !allowNegative) {
            throw new DomainException.InsufficientFunds(
                    "account " + id + " has " + balance.toPlainString() + " " + currency
                            + ", cannot debit " + money.amount().toPlainString());
        }
        this.balance = next;
    }

    public UUID getId() { return id; }
    public String getOwner() { return owner; }
    public String getCurrency() { return currency; }
    public BigDecimal getBalance() { return balance; }
    public boolean isAllowNegative() { return allowNegative; }
    public long getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
}
