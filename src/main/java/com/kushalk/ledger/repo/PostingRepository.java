package com.kushalk.ledger.repo;

import com.kushalk.ledger.domain.Posting;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PostingRepository extends JpaRepository<Posting, UUID> {

    /** Balance is credits minus debits; compare that derivation to the cached column. */
    @Query(value = """
            SELECT a.id AS accountId, a.balance AS cachedBalance, d.derived AS derivedBalance
            FROM accounts a
            JOIN (
                SELECT a2.id AS id,
                       COALESCE(SUM(CASE WHEN p.direction = 'CREDIT' THEN p.amount ELSE -p.amount END), 0) AS derived
                FROM accounts a2 LEFT JOIN postings p ON p.account_id = a2.id
                GROUP BY a2.id
            ) d ON d.id = a.id
            WHERE a.balance <> d.derived
            """, nativeQuery = true)
    List<BalanceDrift> findBalanceDrift();
}
