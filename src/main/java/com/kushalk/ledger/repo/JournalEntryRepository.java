package com.kushalk.ledger.repo;

import com.kushalk.ledger.domain.JournalEntry;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface JournalEntryRepository extends JpaRepository<JournalEntry, UUID> {

    /** Total debited per entry reference, used to match external settlement lines. */
    @Query("""
            select new com.kushalk.ledger.repo.EntryTotal(e.reference, e.currency, sum(p.amount))
            from JournalEntry e join e.postings p
            where p.direction = com.kushalk.ledger.domain.Direction.DEBIT and e.reference in :refs
            group by e.reference, e.currency
            """)
    List<EntryTotal> totalsByReference(@Param("refs") Collection<String> refs);
}
