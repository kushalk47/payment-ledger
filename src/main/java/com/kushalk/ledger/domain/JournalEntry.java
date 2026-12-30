package com.kushalk.ledger.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * An immutable set of postings that must balance: total debits equal total credits.
 * The invariant is checked here before anything is persisted and again by a deferred
 * constraint trigger in PostgreSQL.
 */
@Entity
@Table(name = "journal_entries")
public class JournalEntry {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String reference;

    @Column(nullable = false, length = 3, columnDefinition = "char(3)")
    private String currency;

    private String description;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @OneToMany(mappedBy = "entry", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Posting> postings = new ArrayList<>();

    protected JournalEntry() {
    }

    private JournalEntry(String reference, String currency, String description) {
        this.id = UUID.randomUUID();
        this.reference = reference;
        this.currency = currency;
        this.description = description;
    }

    /** Builds a two-legged entry moving {@code money} from one account to another. */
    public static JournalEntry transfer(String reference, UUID from, UUID to, Money money, String description) {
        if (from.equals(to)) {
            throw new DomainException.InvalidTransfer("source and destination accounts must differ");
        }
        if (!money.isPositive()) {
            throw new DomainException.InvalidTransfer("transfer amount must be positive");
        }
        JournalEntry entry = draft(reference, money.currency(), description);
        entry.post(from, Direction.DEBIT, money);
        entry.post(to, Direction.CREDIT, money);
        entry.assertBalanced();
        return entry;
    }

    /** Starts an empty entry; add legs with {@link #post} then call {@link #assertBalanced()}. */
    public static JournalEntry draft(String reference, String currency, String description) {
        return new JournalEntry(reference, currency, description);
    }

    public JournalEntry post(UUID accountId, Direction direction, Money money) {
        postings.add(new Posting(this, accountId, direction, money));
        return this;
    }

    public void assertBalanced() {
        if (postings.size() < 2) {
            throw new DomainException.UnbalancedEntry("an entry needs at least two postings");
        }
        BigDecimal debits = total(Direction.DEBIT);
        BigDecimal credits = total(Direction.CREDIT);
        if (debits.compareTo(credits) != 0) {
            throw new DomainException.UnbalancedEntry(
                    "debits " + debits.toPlainString() + " != credits " + credits.toPlainString());
        }
        boolean mixed = postings.stream().anyMatch(p -> !p.getCurrency().equals(currency));
        if (mixed) {
            throw new DomainException.CurrencyMismatch("all postings must be in " + currency);
        }
    }

    public BigDecimal total(Direction direction) {
        return postings.stream()
                .filter(p -> p.getDirection() == direction)
                .map(Posting::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public UUID getId() { return id; }
    public String getReference() { return reference; }
    public String getCurrency() { return currency; }
    public String getDescription() { return description; }
    public Instant getCreatedAt() { return createdAt; }
    public List<Posting> getPostings() { return List.copyOf(postings); }
}
