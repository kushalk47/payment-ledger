package com.kushalk.ledger.outbox;

import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountBalanceViewRepository extends JpaRepository<AccountBalanceView, UUID> {

    /** Sets owner and currency; leaves balance alone if a transfer row already exists. */
    @Modifying
    @Query(value = """
            INSERT INTO account_balance_view (account_id, owner, currency) VALUES (:id, :owner, :currency)
            ON CONFLICT (account_id) DO UPDATE
               SET owner = EXCLUDED.owner, currency = EXCLUDED.currency, updated_at = now()
            """, nativeQuery = true)
    int upsertAccount(@Param("id") UUID id, @Param("owner") String owner, @Param("currency") String currency);

    /** Adds a signed delta. Addition commutes, so event arrival order across accounts does not matter. */
    @Modifying
    @Query(value = """
            INSERT INTO account_balance_view (account_id, currency, balance, transfer_count)
            VALUES (:id, :currency, :delta, 1)
            ON CONFLICT (account_id) DO UPDATE
               SET balance = account_balance_view.balance + EXCLUDED.balance,
                   transfer_count = account_balance_view.transfer_count + 1,
                   updated_at = now()
            """, nativeQuery = true)
    int applyDelta(@Param("id") UUID id, @Param("currency") String currency, @Param("delta") BigDecimal delta);
}
